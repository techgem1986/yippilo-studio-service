package com.yippilo.studio.application.content;

import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.content.port.TopicRepository;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.jobs.port.GenerationJobPublisher;
import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.provider.ProviderInvocationService.TextGenerationCommand;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.Topic;
import com.yippilo.studio.domain.content.TopicStatus;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.provider.TaskType;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Topic idea generation, selection and listing (FR-CONT-006/007). Generation runs through the
 * configured TOPIC_IDEATION model route, is guarded by the provider spend-admission gate and
 * records a durable job; duplicate titles are rejected within the series scope.
 */
public final class TopicService {

  private static final int DEFAULT_TOPIC_COUNT = 3;
  private static final int MAX_TOPIC_COUNT = 10;

  private final TopicRepository topicRepository;
  private final ContentSeriesRepository seriesRepository;
  private final PromptTemplateService promptTemplateService;
  private final ProviderInvocationService invocationService;
  private final JobService jobService;
  private final GenerationJobPublisher jobPublisher;
  private final WorkspaceService workspaceService;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public TopicService(
      TopicRepository topicRepository,
      ContentSeriesRepository seriesRepository,
      PromptTemplateService promptTemplateService,
      ProviderInvocationService invocationService,
      JobService jobService,
      GenerationJobPublisher jobPublisher,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.topicRepository = topicRepository;
    this.seriesRepository = seriesRepository;
    this.promptTemplateService = promptTemplateService;
    this.invocationService = invocationService;
    this.jobService = jobService;
    this.jobPublisher = jobPublisher;
    this.workspaceService = workspaceService;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<Topic> list(UUID actorUserId, UUID workspaceId, UUID seriesId) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    requireSeries(workspaceId, seriesId);
    return topicRepository.listBySeries(seriesId);
  }

  /** Validates preconditions, persists a QUEUED job, and dispatches it to RabbitMQ. */
  public BackgroundJob enqueueGenerate(
      UUID actorUserId,
      UUID workspaceId,
      UUID seriesId,
      Integer count,
      String idempotencyKey,
      String requestId) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    requireSeries(workspaceId, seriesId);
    int requested = count == null ? DEFAULT_TOPIC_COUNT : count;
    if (requested < 1 || requested > MAX_TOPIC_COUNT) {
      throw ApplicationException.validation(
          "INVALID_TOPIC_COUNT", "count must be between 1 and " + MAX_TOPIC_COUNT + ".");
    }
    JobService.JobClaim claim =
        jobService.enqueue(
            new JobService.JobStartCommand(
                workspaceId,
                actorUserId,
                "TOPIC_GENERATION",
                GenerationJobPublisher.TOPIC_QUEUE,
                seriesId,
                idempotencyKey));
    if (claim.replayed()) {
      return claim.job();
    }
    try {
      jobPublisher.publishTopic(
          new GenerationJobPublisher.TopicMessage(
              claim.job().id(), workspaceId, actorUserId, seriesId, requested, requestId));
    } catch (RuntimeException exception) {
      jobService.fail(claim.job().id(), "QUEUE_DISPATCH_FAILED");
      throw ApplicationException.serviceUnavailable(
          "QUEUE_DISPATCH_FAILED", "Could not queue the topic generation job.");
    }
    return claim.job();
  }

  /** Worker entry point for a queued topic generation message. */
  public void executeQueued(GenerationJobPublisher.TopicMessage message) {
    java.util.Optional<BackgroundJob> claimed = jobService.claimQueuedOrFailed(message.jobId());
    if (claimed.isEmpty()) {
      return;
    }
    BackgroundJob job = claimed.get();
    try {
      ContentSeries series = requireSeries(message.workspaceId(), message.seriesId());
      runGeneration(
          message.actorUserId(),
          message.workspaceId(),
          series,
          message.count(),
          job,
          message.requestId());
    } catch (ApplicationException exception) {
      jobService.fail(job.id(), exception.code());
    } catch (RuntimeException exception) {
      jobService.fail(job.id(), "UNEXPECTED_ERROR");
    }
  }

  public BackgroundJob generate(
      UUID actorUserId,
      UUID workspaceId,
      UUID seriesId,
      Integer count,
      String idempotencyKey,
      String requestId) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    ContentSeries series = requireSeries(workspaceId, seriesId);
    int requested = count == null ? DEFAULT_TOPIC_COUNT : count;
    if (requested < 1 || requested > MAX_TOPIC_COUNT) {
      throw ApplicationException.validation(
          "INVALID_TOPIC_COUNT", "count must be between 1 and " + MAX_TOPIC_COUNT + ".");
    }
    JobService.JobClaim claim =
        jobService.claim(
            new JobService.JobStartCommand(
                workspaceId,
                actorUserId,
                "TOPIC_GENERATION",
                GenerationJobPublisher.TOPIC_QUEUE,
                seriesId,
                idempotencyKey));
    if (claim.replayed()) {
      return claim.job();
    }
    try {
      return runGeneration(actorUserId, workspaceId, series, requested, claim.job(), requestId);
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
      UUID workspaceId,
      ContentSeries series,
      int requested,
      BackgroundJob job,
      String requestId) {
    jobService.progress(job.id(), 25, "Generating topic ideas");
    String template = promptTemplateService.resolveContent(workspaceId, BuiltinPrompts.TOPIC_KEY);
    Map<String, String> values = ContentPromptContext.seriesValues(series);
    values.put("count", String.valueOf(requested));
    String prompt = PromptRenderer.render(template, values);
    BuiltinPrompts.Builtin builtin = BuiltinPrompts.topic();
    ProviderInvocationService.TextInvocationOutcome outcome =
        invocationService.generateText(
            new TextGenerationCommand(
                workspaceId,
                actorUserId,
                TaskType.TOPIC_IDEATION,
                builtin.systemPrompt(),
                prompt,
                builtin.maxOutputTokens(),
                ContentPromptContext.providerIdempotencyKey(job),
                series.id(),
                requestId));
    List<TopicIdeaParser.TopicIdea> ideas = TopicIdeaParser.parseOrThrow(outcome.result().text());
    int inserted =
        transactions.inTransaction(
            () -> persistTopics(actorUserId, workspaceId, series, requested, ideas, job));
    String message = inserted + (inserted == 1 ? " topic generated" : " topics generated");
    return jobService.complete(job.id(), series.id(), message);
  }

  private int persistTopics(
      UUID actorUserId,
      UUID workspaceId,
      ContentSeries series,
      int requested,
      List<TopicIdeaParser.TopicIdea> ideas,
      BackgroundJob job) {
    Instant now = clock.instant();
    Set<String> knownTitles = new HashSet<>();
    for (Topic existing : topicRepository.listBySeries(series.id())) {
      knownTitles.add(existing.title().toLowerCase(Locale.ROOT));
    }
    List<Topic> candidates = new ArrayList<>();
    for (TopicIdeaParser.TopicIdea idea : ideas) {
      if (candidates.size() >= requested) {
        break;
      }
      if (!knownTitles.add(idea.title().toLowerCase(Locale.ROOT))) {
        continue; // duplicate in batch or already generated for this series
      }
      try {
        candidates.add(
            new Topic(
                idGenerator.nextId(),
                workspaceId,
                series.id(),
                idea.title(),
                idea.angle(),
                idea.score(),
                TopicStatus.IDEA,
                now));
      } catch (IllegalArgumentException exception) {
        throw ContentErrors.invalid("INVALID_TOPIC", exception);
      }
    }
    List<Topic> inserted =
        candidates.isEmpty() ? List.of() : topicRepository.insertIgnoreDuplicates(candidates);
    auditPort.record(
        new AuditEntry(
            workspaceId,
            actorUserId,
            "TOPIC_GENERATED",
            "topic",
            series.id().toString(),
            Map.of(
                "jobId", job.id().toString(),
                "requested", requested,
                "created", inserted.size())));
    return inserted.size();
  }

  public Topic select(UUID actorUserId, UUID workspaceId, UUID topicId) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    return transactions.inTransaction(() -> {
      Topic topic =
          topicRepository
              .findById(topicId)
              .filter(candidate -> candidate.workspaceId().equals(workspaceId))
              .orElseThrow(
                  () -> ApplicationException.notFound("TOPIC_NOT_FOUND", "Topic not found."));
      requireSeries(workspaceId, topic.seriesId());
      topicRepository.clearSelectedInSeries(topic.seriesId(), topic.id());
      topicRepository.updateStatus(topic.id(), TopicStatus.SELECTED);
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "TOPIC_SELECTED",
              "topic",
              topic.id().toString(),
              Map.of("seriesId", topic.seriesId().toString(), "title", topic.title())));
      return topic.withStatus(TopicStatus.SELECTED);
    });
  }

  private ContentSeries requireSeries(UUID workspaceId, UUID seriesId) {
    return seriesRepository
        .findById(seriesId)
        .filter(candidate -> candidate.workspaceId().equals(workspaceId))
        .orElseThrow(() -> ApplicationException.notFound("SERIES_NOT_FOUND", "Series not found."));
  }
}
