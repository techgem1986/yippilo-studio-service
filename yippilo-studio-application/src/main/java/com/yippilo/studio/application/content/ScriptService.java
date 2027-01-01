package com.yippilo.studio.application.content;

import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.content.port.ScriptRepository;
import com.yippilo.studio.application.content.port.TopicRepository;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.jobs.port.GenerationJobPublisher;
import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.provider.ProviderInvocationService.TextGenerationCommand;
import com.yippilo.studio.application.provider.ProviderLimits;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.PlatformMetadata;
import com.yippilo.studio.domain.content.Script;
import com.yippilo.studio.domain.content.ScriptScene;
import com.yippilo.studio.domain.content.ScriptStatus;
import com.yippilo.studio.domain.content.ScriptVersion;
import com.yippilo.studio.domain.content.Topic;
import com.yippilo.studio.domain.content.TopicStatus;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.provider.TaskType;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Script generation, editing, immutable versions, AI rewrite/hook, approval and platform metadata
 * (FR-CONT-008..010, FR-CONT-012). Every paid operation routes through the configured provider task
 * mapping with spend admission; approved scripts are immutable until rejected.
 */
public final class ScriptService {

  /** Script plus its derived scene breakdown, immutable version history and audit notices. */
  public record ScriptDetail(
      Script script, List<ScriptScene> scenes, List<ScriptVersion> versions, List<String> notices) {

    public ScriptDetail {
      notices = notices == null ? List.of() : List.copyOf(notices);
    }

    /** Script detail without audit notices (tests and internal callers that do not need them). */
    public ScriptDetail(Script script, List<ScriptScene> scenes, List<ScriptVersion> versions) {
      this(script, scenes, versions, List.of());
    }
  }

  private static final int MAX_BODY_LENGTH = 50000;
  private static final int MAX_HOOK_LENGTH = 500;

  private final ScriptRepository scriptRepository;
  private final TopicRepository topicRepository;
  private final ContentSeriesRepository seriesRepository;
  private final PromptTemplateService promptTemplateService;
  private final ProviderInvocationService invocationService;
  private final ProviderLimits limits;
  private final JobService jobService;
  private final GenerationJobPublisher jobPublisher;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public ScriptService(
      ScriptRepository scriptRepository,
      TopicRepository topicRepository,
      ContentSeriesRepository seriesRepository,
      PromptTemplateService promptTemplateService,
      ProviderInvocationService invocationService,
      ProviderLimits limits,
      JobService jobService,
      GenerationJobPublisher jobPublisher,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.scriptRepository = scriptRepository;
    this.topicRepository = topicRepository;
    this.seriesRepository = seriesRepository;
    this.promptTemplateService = promptTemplateService;
    this.invocationService = invocationService;
    this.limits = limits;
    this.jobService = jobService;
    this.jobPublisher = jobPublisher;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<ScriptDetail> list(UUID actorUserId, UUID userId, UUID seriesId) {
    ContentAccess.requireOwner(userId, actorUserId);
    if (seriesId != null) {
      requireSeries(userId, seriesId);
    }
    return scriptRepository.listByUser(userId, seriesId).stream().map(this::detail).toList();
  }

  public ScriptDetail get(UUID actorUserId, UUID userId, UUID scriptId) {
    ContentAccess.requireOwner(userId, actorUserId);
    return detail(requireScript(userId, scriptId));
  }

  /**
   * Gate for video project creation: only approved scripts may become video projects (FR-CONT-010).
   * Phase 6 calls this before generating a scene manifest.
   */
  public ScriptDetail requireApproved(UUID actorUserId, UUID userId, UUID scriptId) {
    ScriptDetail detail = get(actorUserId, userId, scriptId);
    if (detail.script().status() != ScriptStatus.APPROVED) {
      throw ApplicationException.conflict(
          "SCRIPT_NOT_APPROVED", "Approve the script before creating a video project.");
    }
    return detail;
  }

  public List<ScriptVersion> listVersions(UUID actorUserId, UUID userId, UUID scriptId) {
    ContentAccess.requireOwner(userId, actorUserId);
    requireScript(userId, scriptId);
    return scriptRepository.listVersions(scriptId);
  }

  /** Validates preconditions, persists a QUEUED job, and dispatches it to RabbitMQ. */
  public BackgroundJob enqueueGenerate(
      UUID actorUserId, UUID userId, UUID topicId, String idempotencyKey, String requestId) {
    ContentAccess.requireOwner(userId, actorUserId);
    Topic topic =
        topicRepository
            .findById(topicId)
            .filter(candidate -> candidate.userId().equals(userId))
            .orElseThrow(
                () -> ApplicationException.notFound("TOPIC_NOT_FOUND", "Topic not found."));
    requireSeries(userId, topic.seriesId());
    if (scriptRepository.findByTopicId(topic.id()).isPresent()) {
      // Allow idempotent replay if the same key already completed for this topic.
      JobService.JobClaim check =
          jobService.enqueue(
              new JobService.JobStartCommand(
                  userId,
                  actorUserId,
                  "SCRIPT_GENERATION",
                  GenerationJobPublisher.SCRIPT_QUEUE,
                  topic.id(),
                  idempotencyKey));
      if (check.replayed()) {
        return check.job();
      }
      jobService.fail(check.job().id(), "SCRIPT_ALREADY_EXISTS");
      throw ApplicationException.conflict(
          "SCRIPT_ALREADY_EXISTS", "A script already exists for this topic.");
    }
    JobService.JobClaim claim =
        jobService.enqueue(
            new JobService.JobStartCommand(
                userId,
                actorUserId,
                "SCRIPT_GENERATION",
                GenerationJobPublisher.SCRIPT_QUEUE,
                topic.id(),
                idempotencyKey));
    if (claim.replayed()) {
      return claim.job();
    }
    try {
      jobPublisher.publishScript(
          new GenerationJobPublisher.ScriptMessage(
              claim.job().id(), userId, actorUserId, topic.id(), requestId));
    } catch (RuntimeException exception) {
      jobService.fail(claim.job().id(), "QUEUE_DISPATCH_FAILED");
      throw ApplicationException.serviceUnavailable(
          "QUEUE_DISPATCH_FAILED", "Could not queue the script generation job.");
    }
    return claim.job();
  }

  /** Worker entry point for a queued script generation message. */
  public void executeQueued(GenerationJobPublisher.ScriptMessage message) {
    java.util.Optional<BackgroundJob> claimed = jobService.claimQueuedOrFailed(message.jobId());
    if (claimed.isEmpty()) {
      return;
    }
    BackgroundJob job = claimed.get();
    try {
      Topic topic =
          topicRepository
              .findById(message.topicId())
              .filter(candidate -> candidate.userId().equals(message.userId()))
              .orElseThrow(
                  () -> ApplicationException.notFound("TOPIC_NOT_FOUND", "Topic not found."));
      ContentSeries series = requireSeries(message.userId(), topic.seriesId());
      runGeneration(
          message.actorUserId(), message.userId(), series, topic, job, message.requestId());
    } catch (ApplicationException exception) {
      jobService.fail(job.id(), exception.code());
    } catch (RuntimeException exception) {
      jobService.fail(job.id(), "UNEXPECTED_ERROR");
    }
  }

  public BackgroundJob generate(
      UUID actorUserId, UUID userId, UUID topicId, String idempotencyKey, String requestId) {
    ContentAccess.requireOwner(userId, actorUserId);
    Topic topic =
        topicRepository
            .findById(topicId)
            .filter(candidate -> candidate.userId().equals(userId))
            .orElseThrow(
                () -> ApplicationException.notFound("TOPIC_NOT_FOUND", "Topic not found."));
    ContentSeries series = requireSeries(userId, topic.seriesId());
    JobService.JobClaim claim =
        jobService.claim(
            new JobService.JobStartCommand(
                userId,
                actorUserId,
                "SCRIPT_GENERATION",
                GenerationJobPublisher.SCRIPT_QUEUE,
                topic.id(),
                idempotencyKey));
    if (claim.replayed()) {
      return claim.job();
    }
    try {
      return runGeneration(actorUserId, userId, series, topic, claim.job(), requestId);
    } catch (ApplicationException exception) {
      jobService.fail(claim.job().id(), exception.code());
      throw exception;
    } catch (RuntimeException exception) {
      jobService.fail(claim.job().id(), "UNEXPECTED_ERROR");
      throw exception;
    }
  }

  private BackgroundJob runGeneration(
      UUID actorUserId,
      UUID userId,
      ContentSeries series,
      Topic topic,
      BackgroundJob job,
      String requestId) {
    if (scriptRepository.findByTopicId(topic.id()).isPresent()) {
      throw ApplicationException.conflict(
          "SCRIPT_ALREADY_EXISTS", "A script already exists for this topic.");
    }
    jobService.progress(job.id(), 25, "Generating script");
    String template = promptTemplateService.resolveContent(userId, BuiltinPrompts.SCRIPT_KEY);
    String prompt =
        PromptRenderer.render(
            template, ContentPromptContext.topicValues(series, topic.title(), topic.angle()));
    BuiltinPrompts.Builtin builtin = BuiltinPrompts.script();
    ProviderInvocationService.TextInvocationOutcome outcome =
        invocationService.generateText(
            new TextGenerationCommand(
                userId,
                actorUserId,
                TaskType.SCRIPT_GENERATION,
                builtin.systemPrompt(),
                prompt,
                limits.clampOutputTokens(builtin.maxOutputTokens()),
                ContentPromptContext.providerIdempotencyKey(job),
                series.id(),
                requestId));
    String body = requireScriptBody(outcome.result().text(), "SCRIPT_GENERATION_EMPTY");
    ScriptDetail stored =
        transactions.inTransaction(
            () -> persistGeneratedScript(actorUserId, userId, series, topic, body));
    return jobService.complete(
        job.id(), stored.script().id(), "Script generated for " + topic.title());
  }

  private ScriptDetail persistGeneratedScript(
      UUID actorUserId, UUID userId, ContentSeries series, Topic topic, String body) {
    Instant now = clock.instant();
    if (scriptRepository.findByTopicId(topic.id()).isPresent()) {
      throw ApplicationException.conflict(
          "SCRIPT_ALREADY_EXISTS", "A script already exists for this topic.");
    }
    int words = ScriptTextAnalyzer.wordCount(body);
    int duration = ScriptTextAnalyzer.estimatedDurationSeconds(words);
    Script script;
    ScriptVersion version;
    try {
      script =
          new Script(
              idGenerator.nextId(),
              userId,
              series.id(),
              topic.id(),
              topic.title(),
              body,
              1,
              ScriptStatus.DRAFT,
              words,
              duration,
              Map.of(),
              now,
              now);
      version =
          new ScriptVersion(
              idGenerator.nextId(),
              script.id(),
              1,
              "Generated from topic",
              body,
              words,
              duration,
              now);
    } catch (IllegalArgumentException exception) {
      throw ContentErrors.invalid("INVALID_SCRIPT", exception);
    }
    scriptRepository.insert(script);
    scriptRepository.insertVersion(version);
    topicRepository.updateStatus(topic.id(), TopicStatus.USED);
    audit(
        userId,
        actorUserId,
        "SCRIPT_GENERATED",
        script.id(),
        Map.of("seriesId", series.id().toString(), "topicId", topic.id().toString()));
    return detail(script, List.of(version));
  }

  public ScriptDetail update(UUID actorUserId, UUID userId, UUID scriptId, String body) {
    ContentAccess.requireOwner(userId, actorUserId);
    String normalized = validateBody(body);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      Script current = requireScriptForUpdate(userId, scriptId);
      if (current.status() == ScriptStatus.APPROVED) {
        throw ApplicationException.conflict(
            "SCRIPT_APPROVED", "Approved scripts are immutable; reject the script before editing.");
      }
      int words = ScriptTextAnalyzer.wordCount(normalized);
      int duration = ScriptTextAnalyzer.estimatedDurationSeconds(words);
      ScriptStatus nextStatus =
          current.status() == ScriptStatus.REJECTED ? ScriptStatus.DRAFT : current.status();
      Script updated = current.withBody(normalized, words, duration, nextStatus, now);
      scriptRepository.update(updated);
      audit(userId, actorUserId, "SCRIPT_UPDATED", scriptId, Map.of("version", updated.version()));
      return detail(updated);
    });
  }

  public ScriptVersion saveVersion(UUID actorUserId, UUID userId, UUID scriptId, String note) {
    ContentAccess.requireOwner(userId, actorUserId);
    if (note == null || note.isBlank() || note.trim().length() > 200) {
      throw ApplicationException.validation(
          "INVALID_SCRIPT_VERSION", "note must be 1..200 characters.");
    }
    String trimmedNote = note.trim();
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      Script current = requireScriptForUpdate(userId, scriptId);
      int nextVersion = current.version() + 1;
      ScriptVersion version;
      try {
        version =
            new ScriptVersion(
                idGenerator.nextId(),
                current.id(),
                nextVersion,
                trimmedNote,
                current.body(),
                current.wordCount(),
                current.estimatedDurationSeconds(),
                now);
      } catch (IllegalArgumentException exception) {
        throw ContentErrors.invalid("INVALID_SCRIPT_VERSION", exception);
      }
      scriptRepository.insertVersion(version);
      scriptRepository.update(current.withVersion(nextVersion, now));
      audit(
          userId,
          actorUserId,
          "SCRIPT_VERSION_SAVED",
          scriptId,
          Map.of("version", nextVersion, "note", trimmedNote));
      return version;
    });
  }

  public ScriptDetail rewrite(UUID actorUserId, UUID userId, UUID scriptId, String requestId) {
    ContentAccess.requireOwner(userId, actorUserId);
    Script script = requireScript(userId, scriptId);
    if (script.status() == ScriptStatus.APPROVED) {
      throw ApplicationException.conflict(
          "SCRIPT_APPROVED", "Approved scripts are immutable; reject the script before rewriting.");
    }
    ContentSeries series = requireSeries(userId, script.seriesId());
    String template = promptTemplateService.resolveContent(userId, BuiltinPrompts.REWRITE_KEY);
    String prompt =
        PromptRenderer.render(template, ContentPromptContext.scriptValues(series, script.body()));
    BuiltinPrompts.Builtin builtin = BuiltinPrompts.rewrite();
    ProviderInvocationService.TextInvocationOutcome outcome =
        invocationService.generateText(
            new TextGenerationCommand(
                userId,
                actorUserId,
                TaskType.SCRIPT_GENERATION,
                builtin.systemPrompt(),
                prompt,
                limits.clampOutputTokens(builtin.maxOutputTokens()),
                null,
                series.id(),
                requestId));
    String newBody = requireScriptBody(outcome.result().text(), "SCRIPT_REWRITE_EMPTY");
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      Script current = requireScriptForUpdate(userId, scriptId);
      if (current.status() == ScriptStatus.APPROVED) {
        throw ApplicationException.conflict(
            "SCRIPT_APPROVED",
            "Approved scripts are immutable; reject the script before rewriting.");
      }
      int words = ScriptTextAnalyzer.wordCount(newBody);
      int duration = ScriptTextAnalyzer.estimatedDurationSeconds(words);
      int nextVersion = current.version() + 1;
      Script updated =
          current
              .withBody(newBody, words, duration, ScriptStatus.DRAFT, now)
              .withVersion(nextVersion, now);
      ScriptVersion version;
      try {
        version =
            new ScriptVersion(
                idGenerator.nextId(),
                scriptId,
                nextVersion,
                "AI rewrite",
                newBody,
                words,
                duration,
                now);
      } catch (IllegalArgumentException exception) {
        throw ContentErrors.invalid("INVALID_SCRIPT_VERSION", exception);
      }
      scriptRepository.update(updated);
      scriptRepository.insertVersion(version);
      audit(userId, actorUserId, "SCRIPT_REWRITTEN", scriptId, Map.of("version", nextVersion));
      return detail(updated);
    });
  }

  public String hook(UUID actorUserId, UUID userId, UUID scriptId, String requestId) {
    ContentAccess.requireOwner(userId, actorUserId);
    Script script = requireScript(userId, scriptId);
    ContentSeries series = requireSeries(userId, script.seriesId());
    String template = promptTemplateService.resolveContent(userId, BuiltinPrompts.HOOK_KEY);
    Map<String, String> values = ContentPromptContext.scriptValues(series, script.body());
    String prompt = PromptRenderer.render(template, values);
    BuiltinPrompts.Builtin builtin = BuiltinPrompts.hook();
    ProviderInvocationService.TextInvocationOutcome outcome =
        invocationService.generateText(
            new TextGenerationCommand(
                userId,
                actorUserId,
                TaskType.SCRIPT_GENERATION,
                builtin.systemPrompt(),
                prompt,
                limits.clampOutputTokens(builtin.maxOutputTokens()),
                null,
                series.id(),
                requestId));
    String hook = firstNonEmptyLine(outcome.result().text());
    if (hook.isEmpty()) {
      throw ApplicationException.providerUnavailable(
          "HOOK_GENERATION_EMPTY", "The model response did not contain a usable hook sentence.");
    }
    if (hook.length() > MAX_HOOK_LENGTH) {
      hook = hook.substring(0, MAX_HOOK_LENGTH).strip();
    }
    audit(userId, actorUserId, "SCRIPT_HOOK_GENERATED", scriptId, Map.of());
    return hook;
  }

  public ScriptDetail approve(UUID actorUserId, UUID userId, UUID scriptId) {
    ContentAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      Script current = requireScriptForUpdate(userId, scriptId);
      if (current.status() == ScriptStatus.APPROVED) {
        throw ApplicationException.conflict(
            "SCRIPT_ALREADY_APPROVED", "The script is already approved.");
      }
      Script updated = current.withStatus(ScriptStatus.APPROVED, now);
      scriptRepository.update(updated);
      audit(userId, actorUserId, "SCRIPT_APPROVED", scriptId, Map.of());
      return detail(updated);
    });
  }

  public ScriptDetail reject(UUID actorUserId, UUID userId, UUID scriptId) {
    ContentAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      Script current = requireScriptForUpdate(userId, scriptId);
      if (current.status() == ScriptStatus.REJECTED) {
        return detail(current);
      }
      Script updated = current.withStatus(ScriptStatus.REJECTED, now);
      scriptRepository.update(updated);
      audit(userId, actorUserId, "SCRIPT_REJECTED", scriptId, Map.of());
      return detail(updated);
    });
  }

  public PlatformMetadata metadata(UUID actorUserId, UUID userId, UUID scriptId, String requestId) {
    ContentAccess.requireOwner(userId, actorUserId);
    Script script = requireScript(userId, scriptId);
    ContentSeries series = requireSeries(userId, script.seriesId());
    String template = promptTemplateService.resolveContent(userId, BuiltinPrompts.METADATA_KEY);
    Map<String, String> values = ContentPromptContext.scriptValues(series, script.body());
    values.put("topicTitle", script.title());
    String prompt = PromptRenderer.render(template, values);
    BuiltinPrompts.Builtin builtin = BuiltinPrompts.metadata();
    ProviderInvocationService.TextInvocationOutcome outcome =
        invocationService.generateText(
            new TextGenerationCommand(
                userId,
                actorUserId,
                TaskType.SCRIPT_GENERATION,
                builtin.systemPrompt(),
                prompt,
                limits.clampOutputTokens(builtin.maxOutputTokens()),
                null,
                series.id(),
                requestId));
    PlatformMetadata metadata;
    try {
      metadata = PlatformMetadataParser.parse(scriptId, outcome.result().text());
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.providerUnavailable(
          "METADATA_FORMAT_INVALID",
          "The model response did not match the required platform metadata format.");
    }
    Instant now = clock.instant();
    transactions.inTransaction(() -> {
      Script current = requireScriptForUpdate(userId, scriptId);
      scriptRepository.update(current.withPlatformMetadata(metadata.toMap(), now));
      audit(userId, actorUserId, "SCRIPT_METADATA_GENERATED", scriptId, Map.of());
      return null;
    });
    return metadata;
  }

  private ScriptDetail detail(Script script) {
    return detail(script, scriptRepository.listVersions(script.id()));
  }

  private ScriptDetail detail(Script script, List<ScriptVersion> versions) {
    ContentSeries series = seriesRepository.findById(script.seriesId()).orElse(null);
    String style = series == null ? "Cinematic" : series.visualStyle();
    com.yippilo.studio.domain.content.AspectRatio ratio =
        series == null
            ? com.yippilo.studio.domain.content.AspectRatio.PORTRAIT
            : series.aspectRatio();
    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(script.id(), script.body(), style, ratio);
    // Deterministic script audit (P2.1): a shot with no spoken line or no visual description, a
    // visual that asks for lettering the no-text rule forbids, a picture showing what the same shot
    // says is absent, or two shots repeating one picture — all reported before any paid image call.
    List<String> notices =
        ScriptTextAnalyzer.audit(script.body()).stream()
            .map(ScriptTextAnalyzer.ScriptIssue::message)
            .toList();
    return new ScriptDetail(script, scenes, versions, notices);
  }

  private Script requireScript(UUID userId, UUID scriptId) {
    return scriptRepository
        .findById(scriptId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() -> ApplicationException.notFound("SCRIPT_NOT_FOUND", "Script not found."));
  }

  private Script requireScriptForUpdate(UUID userId, UUID scriptId) {
    return scriptRepository
        .findByIdForUpdate(scriptId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() -> ApplicationException.notFound("SCRIPT_NOT_FOUND", "Script not found."));
  }

  private ContentSeries requireSeries(UUID userId, UUID seriesId) {
    return seriesRepository
        .findById(seriesId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() -> ApplicationException.notFound("SERIES_NOT_FOUND", "Series not found."));
  }

  private static String validateBody(String body) {
    if (body == null || body.isBlank()) {
      throw ApplicationException.validation("INVALID_SCRIPT_BODY", "body must not be blank.");
    }
    if (body.length() > MAX_BODY_LENGTH) {
      throw ApplicationException.validation(
          "INVALID_SCRIPT_BODY", "body must be at most " + MAX_BODY_LENGTH + " characters.");
    }
    return body;
  }

  private static String requireScriptBody(String text, String code) {
    if (text == null || text.isBlank()) {
      throw ApplicationException.providerUnavailable(
          code, "The model response did not contain a script.");
    }
    String trimmed = text.strip();
    if (trimmed.length() > MAX_BODY_LENGTH) {
      throw ApplicationException.providerUnavailable(
          code, "The generated script exceeds the maximum length of " + MAX_BODY_LENGTH + ".");
    }
    return trimmed;
  }

  private static String firstNonEmptyLine(String text) {
    if (text == null) {
      return "";
    }
    for (String rawLine : text.split("\\R")) {
      String line = rawLine.strip();
      if (line.isEmpty() || line.startsWith("```") || line.equalsIgnoreCase("[HOOK]")) {
        continue;
      }
      while (line.length() >= 2
          && ((line.startsWith("\"") && line.endsWith("\""))
              || (line.startsWith("'") && line.endsWith("'"))
              || (line.startsWith("`") && line.endsWith("`")))) {
        line = line.substring(1, line.length() - 1).strip();
      }
      if (!line.isEmpty()) {
        return line;
      }
    }
    return "";
  }

  private void audit(
      UUID userId, UUID actorUserId, String action, UUID scriptId, Map<String, Object> detail) {
    auditPort.record(
        new AuditEntry(userId, actorUserId, action, "script", scriptId.toString(), detail));
  }
}
