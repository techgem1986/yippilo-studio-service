package com.yippilo.studio.application.automation;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.TopicService;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.media.MediaGenerationService;
import com.yippilo.studio.application.notification.NotificationService;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.social.PublishingJobService;
import com.yippilo.studio.application.social.SocialAccountService;
import com.yippilo.studio.application.video.VideoProjectService;
import com.yippilo.studio.application.video.VideoRenderService;
import com.yippilo.studio.domain.automation.AutomationApprovalMode;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import com.yippilo.studio.domain.content.ScriptScene;
import com.yippilo.studio.domain.content.Topic;
import com.yippilo.studio.domain.content.TopicStatus;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.jobs.JobStatus;
import com.yippilo.studio.domain.notification.NotificationLevel;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import com.yippilo.studio.domain.video.VideoScene;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Automation workflow orchestration (FR-AUTO-002..009): topic → script → approval gate → video
 * project → scene media → approval gate → render → per-destination publishing with its own approval
 * gate. Every paid step uses a run-scoped idempotency key (a retried run cannot double-charge) and
 * a denial at any boundary (budget, expired account, provider failure) pauses the configuration
 * with a persisted notification instead of silently continuing.
 */
public final class AutomationWorkflowService {

  /** Per-run timing controls for waiting on the asynchronous render job. */
  public record Settings(long renderTimeoutMs, long pollIntervalMs) {
    public Settings {
      renderTimeoutMs = Math.max(1000L, renderTimeoutMs);
      pollIntervalMs = Math.max(50L, pollIntervalMs);
    }
  }

  private final AutomationConfigRepository configRepository;
  private final AutomationRunRepository runRepository;
  private final AutomationAdmissionService admissionService;
  private final TopicService topicService;
  private final ScriptService scriptService;
  private final VideoProjectService videoProjectService;
  private final VideoRenderService videoRenderService;
  private final MediaGenerationService mediaGenerationService;
  private final PublishingJobService publishingJobService;
  private final SocialAccountService socialAccountService;
  private final JobService jobService;
  private final NotificationService notificationService;
  private final AuditPort auditPort;
  private final Clock clock;
  private final Settings settings;

  public AutomationWorkflowService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationAdmissionService admissionService,
      TopicService topicService,
      ScriptService scriptService,
      VideoProjectService videoProjectService,
      VideoRenderService videoRenderService,
      MediaGenerationService mediaGenerationService,
      PublishingJobService publishingJobService,
      SocialAccountService socialAccountService,
      JobService jobService,
      NotificationService notificationService,
      AuditPort auditPort,
      Clock clock,
      Settings settings) {
    this.configRepository = configRepository;
    this.runRepository = runRepository;
    this.admissionService = admissionService;
    this.topicService = topicService;
    this.scriptService = scriptService;
    this.videoProjectService = videoProjectService;
    this.videoRenderService = videoRenderService;
    this.mediaGenerationService = mediaGenerationService;
    this.publishingJobService = publishingJobService;
    this.socialAccountService = socialAccountService;
    this.jobService = jobService;
    this.notificationService = notificationService;
    this.auditPort = auditPort;
    this.clock = clock;
    this.settings = settings;
  }

  /** Executes a claimed run and returns its persisted final state. */
  public AutomationRun executeRun(UUID runId) {
    AutomationRun run =
        runRepository
            .findById(runId)
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "AUTOMATION_RUN_NOT_FOUND", "Automation run not found."));
    Optional<AutomationConfig> maybeConfig = configRepository.findById(run.configId());
    if (maybeConfig.isEmpty()) {
      return finish(
          run,
          RunOutcome.FAILED,
          run.stage(),
          "AUTOMATION_CONFIG_MISSING: the configuration no longer exists.",
          null,
          null);
    }
    AutomationConfig config = maybeConfig.get();
    if (config.createdBy() == null) {
      return fail(
          run,
          config,
          run.stage(),
          "AUTOMATION_OWNER_MISSING: the configuration has no owning user to run as.",
          false,
          null,
          null);
    }
    try {
      return orchestrate(run, config, config.createdBy());
    } catch (ApplicationException exception) {
      return fail(
          run,
          config,
          run.stage(),
          exception.code() + ": " + exception.getMessage(),
          isPauseWorthy(exception.code()),
          null,
          null);
    } catch (RuntimeException exception) {
      return fail(
          run,
          config,
          run.stage(),
          "AUTOMATION_STEP_FAILED: " + exception.getMessage(),
          false,
          null,
          null);
    }
  }

  /** Runs the workflow steps in order, persisting the stage after each step. */
  private AutomationRun orchestrate(AutomationRun started, AutomationConfig config, UUID actor) {
    UUID workspaceId = config.workspaceId();
    AutomationRun run = started;

    AutomationAdmissionService.Decision decision = admissionService.check(config);
    if (!decision.allowed()) {
      return fail(
          run,
          config,
          AutomationStage.TOPIC_GENERATION,
          decision.code() + ": " + decision.detail(),
          true,
          null,
          null);
    }

    BackgroundJob topicJob =
        topicService.generate(
            actor, workspaceId, config.seriesId(), 1, key(run, "topic"), key(run, "topic"));
    requireSucceeded(topicJob, "TOPIC_GENERATION");
    // Topic generation completes with the series as its entity; the newest idea becomes the pick.
    UUID topicId =
        topicService.list(actor, workspaceId, config.seriesId()).stream()
            .filter(topic -> topic.status() == TopicStatus.IDEA)
            .findFirst()
            .map(Topic::id)
            .orElseThrow(() ->
                ApplicationException.serviceUnavailable(
                    "AUTOMATION_TOPIC_GENERATION_FAILED",
                    "No new topic idea was produced for the series."));
    topicService.select(actor, workspaceId, topicId);

    run = persist(run, AutomationStage.SCRIPT_GENERATION, null, null);
    BackgroundJob scriptJob =
        scriptService.generate(actor, workspaceId, topicId, key(run, "script"), key(run, "script"));
    UUID scriptId = requireSucceeded(scriptJob, "SCRIPT_GENERATION");
    run = persist(run, AutomationStage.SCRIPT_APPROVAL, scriptId, null);

    if (config.scriptApproval() == AutomationApprovalMode.MANUAL) {
      return finish(
          run,
          RunOutcome.SUCCEEDED,
          AutomationStage.SCRIPT_APPROVAL,
          "Awaiting manual script approval before the video project is created (FR-AUTO-007).",
          scriptId,
          null);
    }
    scriptService.approve(actor, workspaceId, scriptId);
    return continueAfterScript(run, config, actor, scriptId);
  }

  /** Continues the workflow once the script is approved: project, media, render, publishing. */
  private AutomationRun continueAfterScript(
      AutomationRun run, AutomationConfig config, UUID actor, UUID scriptId) {
    UUID workspaceId = config.workspaceId();
    VideoProjectService.ProjectDetail project =
        videoProjectService.createFromScript(
            actor, workspaceId, new VideoProjectService.CreateVideoCommand(scriptId, null));
    UUID projectId = project.project().id();
    run = persist(run, AutomationStage.MEDIA_GENERATION, scriptId, projectId);

    for (VideoScene scene : project.scenes()) {
      BackgroundJob imageJob =
          mediaGenerationService.generateImage(
              actor,
              workspaceId,
              new MediaGenerationService.GenerateImageCommand(
                  config.seriesId(),
                  scriptId,
                  scene.id(),
                  null,
                  null,
                  null,
                  null,
                  key(run, "scene-" + scene.id()),
                  key(run, "scene-" + scene.id())));
      UUID assetId = requireSucceeded(imageJob, "MEDIA_GENERATION");
      videoProjectService.updateScene(
          actor,
          workspaceId,
          projectId,
          scene.id(),
          new VideoProjectService.UpdateSceneCommand(null, assetId, null, null, null, null));
    }
    List<String> audioNotices = generateAudioTracks(run, config, actor, scriptId, project);
    run = persist(run, AutomationStage.VIDEO_APPROVAL, scriptId, projectId);

    if (config.videoApproval() == AutomationApprovalMode.MANUAL) {
      return finish(
          run,
          RunOutcome.SUCCEEDED,
          AutomationStage.VIDEO_APPROVAL,
          withNotices(
              "Awaiting manual video approval before rendering (FR-AUTO-007).", audioNotices),
          scriptId,
          projectId);
    }

    run = persist(run, AutomationStage.RENDERING, scriptId, projectId);
    BackgroundJob renderJob =
        videoRenderService.requestRender(
            actor,
            workspaceId,
            projectId,
            new VideoRenderService.RenderCommand("STANDARD", key(run, "render")));
    requireRenderFinished(workspaceId, renderJob, "RENDERING");
    run = persist(run, AutomationStage.PUBLISHING, scriptId, projectId);

    return publish(run, config, actor, scriptId, projectId, audioNotices);
  }

  /**
   * Generates best-effort voiceover narration and background music matching the guided video
   * journey (/journey). A missing route or transient provider error is recorded as a run notice
   * instead of blocking rendering.
   */
  private List<String> generateAudioTracks(
      AutomationRun run,
      AutomationConfig config,
      UUID actor,
      UUID scriptId,
      VideoProjectService.ProjectDetail project) {
    UUID workspaceId = config.workspaceId();
    UUID projectId = project.project().id();
    List<String> notices = new ArrayList<>();

    String narrationText = resolveNarrationText(actor, workspaceId, scriptId, project.scenes());
    if (project.project().narrationTrackId() == null && !narrationText.isEmpty()) {
      try {
        BackgroundJob narrationJob =
            mediaGenerationService.generateNarration(
                actor,
                workspaceId,
                new MediaGenerationService.GenerateNarrationCommand(
                    config.seriesId(),
                    scriptId,
                    null,
                    narrationText,
                    null,
                    null,
                    key(run, "narration"),
                    key(run, "narration")));
        UUID narrationAssetId = requireSucceeded(narrationJob, "VOICE_GENERATION");
        videoProjectService.updateSettings(
            actor,
            workspaceId,
            projectId,
            new VideoProjectService.UpdateSettingsCommand(
                null, null, null, null, null, null, null, false, narrationAssetId, false));
      } catch (ApplicationException exception) {
        notices.add("Voiceover skipped: " + exception.code());
      } catch (RuntimeException exception) {
        notices.add("Voiceover skipped: " + exception.getMessage());
      }
    }

    if (project.project().musicTrackId() == null) {
      int totalSeconds =
          project.scenes().stream()
              .map(VideoScene::durationSeconds)
              .reduce(BigDecimal.ZERO, BigDecimal::add)
              .intValue();
      int clampedSeconds = Math.max(3, Math.min(300, totalSeconds));
      String musicPrompt =
          "Background music bed for a short-form social video: " + project.project().title();
      try {
        BackgroundJob musicJob =
            mediaGenerationService.generateMusic(
                actor,
                workspaceId,
                new MediaGenerationService.GenerateMusicCommand(
                    config.seriesId(),
                    scriptId,
                    null,
                    musicPrompt,
                    null,
                    clampedSeconds,
                    key(run, "music"),
                    key(run, "music")));
        UUID musicAssetId = requireSucceeded(musicJob, "MUSIC_GENERATION");
        videoProjectService.updateSettings(
            actor,
            workspaceId,
            projectId,
            new VideoProjectService.UpdateSettingsCommand(
                null, null, null, null, null, null, musicAssetId, false, null, false));
      } catch (ApplicationException exception) {
        notices.add("Background music skipped: " + exception.code());
      } catch (RuntimeException exception) {
        notices.add("Background music skipped: " + exception.getMessage());
      }
    }

    return notices;
  }

  private String resolveNarrationText(
      UUID actor, UUID workspaceId, UUID scriptId, List<VideoScene> scenes) {
    List<String> lines = List.of();
    try {
      ScriptService.ScriptDetail detail = scriptService.get(actor, workspaceId, scriptId);
      if (!detail.scenes().isEmpty()) {
        lines = detail.scenes().stream().map(ScriptScene::narration).toList();
      }
    } catch (RuntimeException ignored) {
      // Fall back to the project's copied scene narration lines.
    }
    if (lines.isEmpty()) {
      lines = scenes.stream().map(VideoScene::narration).toList();
    }
    return lines.stream()
        .filter(text -> text != null && !text.isBlank())
        .collect(Collectors.joining(" "))
        .replaceAll("\\s+", " ")
        .trim();
  }

  private static String withNotices(String message, List<String> notices) {
    if (notices == null || notices.isEmpty()) {
      return message;
    }
    return message + " " + String.join("; ", notices);
  }

  /** Creates one publishing job per configured destination after the render succeeded. */
  private AutomationRun publish(
      AutomationRun run,
      AutomationConfig config,
      UUID actor,
      UUID scriptId,
      UUID projectId,
      List<String> notices) {
    UUID workspaceId = config.workspaceId();
    if (!config.autoPublish() || config.destinations().isEmpty()) {
      return finish(
          run,
          RunOutcome.SUCCEEDED,
          AutomationStage.COMPLETED,
          withNotices(
              config.autoPublish()
                  ? "No publishing destinations configured; publishing skipped."
                  : "Automatic publishing is disabled for this automation.",
              notices),
          scriptId,
          projectId);
    }
    boolean requireApproval = config.publishingApproval() == AutomationApprovalMode.MANUAL;
    java.util.List<SocialAccount> accounts = socialAccountService.list(actor, workspaceId);
    Instant now = clock.instant();
    int scheduled = 0;
    for (String destination : config.destinations()) {
      SocialPlatform platform = SocialPlatform.valueOf(destination);
      Optional<SocialAccount> account =
          accounts.stream().filter(candidate -> candidate.platform() == platform).findFirst();
      if (account.isEmpty() || !account.get().isConnected(now)) {
        String detail =
            account.isEmpty()
                ? "No " + platform + " account is connected"
                : "The "
                    + platform
                    + " account "
                    + account.get().accountName()
                    + " authorization expired";
        return fail(
            run,
            config,
            AutomationStage.PUBLISHING,
            "ACCOUNT_NOT_CONNECTED: "
                + detail
                + ". Reconnect the account and resume the automation.",
            true,
            scriptId,
            projectId);
      }
      publishingJobService.create(
          actor,
          workspaceId,
          new PublishingJobService.CreatePublishingJobCommand(
              projectId,
              account.get().id(),
              now,
              null,
              null,
              null,
              requireApproval,
              key(run, "publish-" + platform.name())));
      scheduled++;
    }
    if (requireApproval) {
      return finish(
          run,
          RunOutcome.SUCCEEDED,
          AutomationStage.PUBLISHING,
          withNotices(
              "Created " + scheduled + " publishing job(s) awaiting manual approval (FR-AUTO-007).",
              notices),
          scriptId,
          projectId);
    }
    return finish(
        run,
        RunOutcome.SUCCEEDED,
        AutomationStage.COMPLETED,
        withNotices("Rendered and scheduled " + scheduled + " publishing job(s).", notices),
        scriptId,
        projectId);
  }

  private UUID requireSucceeded(BackgroundJob job, String step) {
    if (job == null) {
      throw ApplicationException.serviceUnavailable(
          "AUTOMATION_" + step + "_FAILED", "The " + step + " job could not be started.");
    }
    if (job.status() != JobStatus.SUCCEEDED) {
      String detail = job.errorDetail() == null ? String.valueOf(job.status()) : job.errorDetail();
      throw ApplicationException.serviceUnavailable(
          "AUTOMATION_" + step + "_FAILED", step + " failed: " + detail);
    }
    if (job.entityId() == null) {
      throw ApplicationException.serviceUnavailable(
          "AUTOMATION_" + step + "_FAILED", step + " produced no result entity.");
    }
    return job.entityId();
  }

  private void requireRenderFinished(UUID workspaceId, BackgroundJob job, String step) {
    long deadline = System.currentTimeMillis() + settings.renderTimeoutMs();
    BackgroundJob current = job;
    while (current != null
        && (current.status() == JobStatus.QUEUED || current.status() == JobStatus.RUNNING)) {
      if (System.currentTimeMillis() >= deadline) {
        throw ApplicationException.serviceUnavailable(
            "AUTOMATION_" + step + "_TIMEOUT",
            "The render did not finish within "
                + (settings.renderTimeoutMs() / 1000)
                + " seconds.");
      }
      try {
        Thread.sleep(settings.pollIntervalMs());
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        throw ApplicationException.serviceUnavailable(
            "AUTOMATION_" + step + "_INTERRUPTED", "The automation run was interrupted.");
      }
      current = jobService.get(workspaceId, job.id());
    }
    if (current == null || current.status() != JobStatus.SUCCEEDED) {
      String detail =
          current == null || current.errorDetail() == null
              ? "render job did not succeed"
              : current.errorDetail();
      throw ApplicationException.serviceUnavailable(
          "AUTOMATION_" + step + "_FAILED", step + " failed: " + detail);
    }
  }

  private AutomationRun persist(
      AutomationRun run, AutomationStage stage, UUID scriptId, UUID videoId) {
    return runRepository.update(run.withProgress(stage, scriptId, videoId));
  }

  private AutomationRun finish(
      AutomationRun run,
      RunOutcome outcome,
      AutomationStage stage,
      String note,
      UUID scriptId,
      UUID videoId) {
    AutomationRun finished =
        run.finish(outcome, stage, truncate(note), scriptId, videoId, clock.instant());
    AutomationRun stored = runRepository.update(finished);
    auditPort.record(
        new AuditEntry(
            run.workspaceId(),
            null,
            outcome == RunOutcome.FAILED ? "AUTOMATION_RUN_FAILED" : "AUTOMATION_RUN_COMPLETED",
            "automation_run",
            run.id().toString(),
            Map.of(
                "configId", run.configId().toString(),
                "stage", stage.name(),
                "outcome", outcome.name())));
    return stored;
  }

  /** Fails a run, optionally pausing the configuration and raising a persisted notification. */
  private AutomationRun fail(
      AutomationRun run,
      AutomationConfig config,
      AutomationStage stage,
      String note,
      boolean pauseConfiguration,
      UUID scriptId,
      UUID videoId) {
    if (pauseConfiguration) {
      AutomationConfig latest = configRepository.findById(config.id()).orElse(config);
      Instant now = clock.instant();
      if (!latest.paused()) {
        configRepository.update(latest.withPaused(true, truncate(note), now));
      }
      notificationService.notify(
          config.workspaceId(),
          NotificationLevel.WARNING,
          "Automation paused: " + pauseTitle(note),
          truncate(note));
    } else {
      notificationService.notify(
          config.workspaceId(), NotificationLevel.ERROR, "Automation run failed", truncate(note));
    }
    return finish(run, RunOutcome.FAILED, stage, note, scriptId, videoId);
  }

  private static boolean isPauseWorthy(String code) {
    return code != null
        && (code.equals("AUTOMATION_BUDGET_EXHAUSTED")
            || code.equals("BUDGET_EXHAUSTED")
            || code.equals("CREDIT_EXHAUSTED")
            || code.equals("COST_UNKNOWN_FOR_BUDGET"));
  }

  private static String pauseTitle(String note) {
    int colon = note == null ? -1 : note.indexOf(':');
    return colon > 0 ? note.substring(0, colon) : "budget or authorization boundary";
  }

  private static String truncate(String value) {
    if (value == null) {
      return null;
    }
    return value.length() <= AutomationRun.MAX_NOTE_LENGTH
        ? value
        : value.substring(0, AutomationRun.MAX_NOTE_LENGTH);
  }

  private static String key(AutomationRun run, String step) {
    return "auto:" + run.id() + ":" + step;
  }
}
