package com.yippilo.studio.application.automation;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.TopicService;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.media.MediaGenerationService;
import com.yippilo.studio.application.notification.NotificationService;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.PublishingJobService;
import com.yippilo.studio.application.social.SocialAccountService;
import com.yippilo.studio.application.video.RenderQualityCheck;
import com.yippilo.studio.application.video.RenderQualityGate;
import com.yippilo.studio.application.video.VideoProjectService;
import com.yippilo.studio.application.video.VideoRenderService;
import com.yippilo.studio.domain.automation.AutomationApprovalMode;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import com.yippilo.studio.domain.content.JourneyCatalog;
import com.yippilo.studio.domain.content.ScriptScene;
import com.yippilo.studio.domain.content.SpeechVoiceCatalog;
import com.yippilo.studio.domain.content.Topic;
import com.yippilo.studio.domain.content.TopicStatus;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.jobs.JobStatus;
import com.yippilo.studio.domain.notification.NotificationLevel;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import com.yippilo.studio.domain.video.SubtitleStyle;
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
 * gate. Paid steps use run-scoped idempotency keys; a key alone does not make an uncertain
 * provider outcome safe to replay. Failures are persisted and may pause the configuration.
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
  private final ContentSeriesRepository seriesRepository;
  private final VideoProjectService videoProjectService;
  private final VideoRenderService videoRenderService;
  private final MediaGenerationService mediaGenerationService;
  private final PublishingJobService publishingJobService;
  private final SocialAccountService socialAccountService;
  private final JobService jobService;
  private final NotificationService notificationService;
  private final RenderQualityGate qualityGate;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final Clock clock;
  private final Settings settings;

  public AutomationWorkflowService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationAdmissionService admissionService,
      TopicService topicService,
      ScriptService scriptService,
      ContentSeriesRepository seriesRepository,
      VideoProjectService videoProjectService,
      VideoRenderService videoRenderService,
      MediaGenerationService mediaGenerationService,
      PublishingJobService publishingJobService,
      SocialAccountService socialAccountService,
      JobService jobService,
      NotificationService notificationService,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock,
      Settings settings) {
    this(
        configRepository,
        runRepository,
        admissionService,
        topicService,
        scriptService,
        seriesRepository,
        videoProjectService,
        videoRenderService,
        mediaGenerationService,
        publishingJobService,
        socialAccountService,
        jobService,
        notificationService,
        RenderQualityGate.reportOnly(),
        auditPort,
        transactions,
        clock,
        settings);
  }

  public AutomationWorkflowService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationAdmissionService admissionService,
      TopicService topicService,
      ScriptService scriptService,
      ContentSeriesRepository seriesRepository,
      VideoProjectService videoProjectService,
      VideoRenderService videoRenderService,
      MediaGenerationService mediaGenerationService,
      PublishingJobService publishingJobService,
      SocialAccountService socialAccountService,
      JobService jobService,
      NotificationService notificationService,
      RenderQualityGate qualityGate,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock,
      Settings settings) {
    this.configRepository = configRepository;
    this.runRepository = runRepository;
    this.admissionService = admissionService;
    this.topicService = topicService;
    this.scriptService = scriptService;
    this.seriesRepository = seriesRepository;
    this.videoProjectService = videoProjectService;
    this.videoRenderService = videoRenderService;
    this.mediaGenerationService = mediaGenerationService;
    this.publishingJobService = publishingJobService;
    this.socialAccountService = socialAccountService;
    this.jobService = jobService;
    this.notificationService = notificationService;
    this.qualityGate = qualityGate == null ? RenderQualityGate.reportOnly() : qualityGate;
    this.auditPort = auditPort;
    this.transactions = transactions;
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
    RunProgress progress = new RunProgress(run);
    try {
      return orchestrate(progress, config, config.createdBy());
    } catch (ApplicationException exception) {
      return fail(
          progress.current(),
          config,
          progress.current().stage(),
          exception.code() + ": " + exception.getMessage(),
          isPauseWorthy(exception.code()),
          null,
          null);
    } catch (RuntimeException exception) {
      return fail(
          progress.current(),
          config,
          progress.current().stage(),
          "AUTOMATION_STEP_FAILED: " + exception.getMessage(),
          false,
          null,
          null);
    }
  }

  /**
   * Latest persisted state of a run in flight. A run is advanced step by step, so a failure must be
   * recorded against the stage it actually reached (not the stage the run started in).
   */
  private static final class RunProgress {
    private AutomationRun run;

    RunProgress(AutomationRun run) {
      this.run = run;
    }

    AutomationRun current() {
      return run;
    }

    AutomationRun advance(AutomationRun next) {
      this.run = next;
      return next;
    }
  }

  /** Runs the workflow steps in order, persisting the stage after each step. */
  private AutomationRun orchestrate(RunProgress progress, AutomationConfig config, UUID actor) {
    UUID userId = config.userId();
    AutomationRun run = progress.current();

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

    UUID runId = run.id();
    UUID topicId = runRepository.findCheckpointTopic(runId).orElseGet(() -> {
      AutomationRun current = progress.current();
      BackgroundJob topicJob =
          topicService.generate(
              actor, userId, config.seriesId(), 1, key(current, "topic"), key(current, "topic"));
      requireSucceeded(topicJob, "TOPIC_GENERATION");
      // Topic generation completes with the series as its entity; the newest idea becomes the pick.
      UUID selected =
          topicService.list(actor, userId, config.seriesId()).stream()
              .filter(topic -> topic.status() == TopicStatus.IDEA)
              .findFirst()
              .map(Topic::id)
              .orElseThrow(() ->
                  ApplicationException.serviceUnavailable(
                      "AUTOMATION_TOPIC_GENERATION_FAILED",
                      "No new topic idea was produced for the series."));
      return runRepository.checkpointTopic(runId, selected);
    });
    topicService.select(actor, userId, topicId);

    run = progress.advance(persist(run, AutomationStage.SCRIPT_GENERATION, null, null));
    BackgroundJob scriptJob =
        scriptService.generate(actor, userId, topicId, key(run, "script"), key(run, "script"));
    UUID scriptId = requireSucceeded(scriptJob, "SCRIPT_GENERATION");
    run = progress.advance(persist(run, AutomationStage.SCRIPT_APPROVAL, scriptId, null));

    if (config.scriptApproval() == AutomationApprovalMode.MANUAL) {
      return finish(
          run,
          RunOutcome.SUCCEEDED,
          AutomationStage.SCRIPT_APPROVAL,
          "Awaiting manual script approval before the video project is created (FR-AUTO-007).",
          scriptId,
          null);
    }
    scriptService.approve(actor, userId, scriptId);
    return continueAfterScript(progress, config, actor, scriptId);
  }

  /** Continues the workflow once the script is approved: project, media, render, publishing. */
  private AutomationRun continueAfterScript(
      RunProgress progress, AutomationConfig config, UUID actor, UUID scriptId) {
    UUID userId = config.userId();
    AutomationRun run = progress.current();
    JourneySettings journey = journeySettings(config.seriesId());
    run = progress.advance(persist(run, AutomationStage.VIDEO_PROJECT, scriptId, null));
    AutomationRun projectStage = run;
    VideoProjectService.ProjectDetail project =
        transactions.inTransaction(() -> {
          VideoProjectService.ProjectDetail created =
              videoProjectService.createFromScript(
                  actor, userId, new VideoProjectService.CreateVideoCommand(scriptId, null));
          persist(projectStage, AutomationStage.VIDEO_PROJECT, scriptId, created.project().id());
          return created;
        });
    UUID projectId = project.project().id();
    run = progress.advance(projectStage.withProgress(AutomationStage.VIDEO_PROJECT, scriptId, projectId));
    applyCaptionStyle(actor, userId, projectId, journey);
    run = progress.advance(persist(run, AutomationStage.MEDIA_GENERATION, scriptId, projectId));

    // The media pipeline derives scene context from the approved script's breakdown, so a project
    // scene (which carries its own id) must be mapped back to the breakdown scene it was built from
    // — same scene number, hence the same narration, visual prompt and duration.
    Map<Integer, UUID> scriptSceneIds = scriptSceneIds(actor, userId, scriptId);
    boolean firstScene = true;
    for (VideoScene scene : project.scenes()) {
      BackgroundJob mediaJob =
          generateSceneMedia(
              actor,
              config,
              scriptId,
              scene,
              scriptSceneIds.get(scene.sceneNumber()),
              journey,
              firstScene && journey.animatedHook(),
              key(run, "scene-" + scene.id()),
              key(run, "hook-" + scene.id()));
      firstScene = false;
      UUID assetId = requireSucceeded(mediaJob, "MEDIA_GENERATION");
      videoProjectService.updateScene(
          actor,
          userId,
          projectId,
          scene.id(),
          new VideoProjectService.UpdateSceneCommand(null, assetId, null, null, null, null));
    }
    List<String> audioNotices = generateAudioTracks(run, config, actor, scriptId, project, journey);
    run = progress.advance(persist(run, AutomationStage.VIDEO_APPROVAL, scriptId, projectId));

    // Publish quality gate (FR-VID-015): a video that cannot pass stops here, even in AUTO mode,
    // so the creator can fix the image or caption instead of publishing a flawed video.
    RenderQualityCheck.Report gate = videoProjectService.qualityReport(actor, userId, projectId);
    if (qualityGate.enforcing() && gate != null && !gate.publishable()) {
      return finish(
          run,
          RunOutcome.SUCCEEDED,
          AutomationStage.VIDEO_APPROVAL,
          withNotices(gate.summary(), audioNotices),
          scriptId,
          projectId);
    }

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

    run = progress.advance(persist(run, AutomationStage.RENDERING, scriptId, projectId));
    BackgroundJob renderJob =
        videoRenderService.requestRender(
            actor,
            userId,
            projectId,
            new VideoRenderService.RenderCommand("STANDARD", key(run, "render")));
    requireRenderFinished(userId, renderJob, "RENDERING");

    // Publication gate (REQ-VQ-09): the report stored on this exact render decides whether the run
    // may create publishing jobs. A successful render is not proof of quality approval.
    RenderQualityGate.Decision publicationGate =
        qualityGate.check(videoRenderService.latestSuccessfulRender(actor, userId, projectId));
    if (publicationGate.holding()) {
      auditPort.record(
          new AuditEntry(
              userId,
              actor,
              publicationGate.allowed()
                  ? "AUTOMATION_QUALITY_GATE_OBSERVED"
                  : "AUTOMATION_QUALITY_GATE_HELD",
              "automation_run",
              run.id().toString(),
              Map.of(
                  "projectId", projectId.toString(),
                  "code", publicationGate.code(),
                  "mode", qualityGate.mode().name())));
    }
    if (!publicationGate.allowed()) {
      return finish(
          run,
          RunOutcome.SUCCEEDED,
          AutomationStage.VIDEO_APPROVAL,
          withNotices(
              "Quality gate held the video for review ("
                  + publicationGate.code()
                  + "): "
                  + publicationGate.detail(),
              audioNotices),
          scriptId,
          projectId);
    }
    if (publicationGate.holding()) {
      audioNotices = new ArrayList<>(audioNotices);
      audioNotices.add(
          "Quality gate observed: "
              + publicationGate.code()
              + " ("
              + publicationGate.detail()
              + ")");
    }
    run = progress.advance(persist(run, AutomationStage.PUBLISHING, scriptId, projectId));

    return publish(
        run, config, actor, scriptId, projectId, project.project().title(), audioNotices);
  }

  /**
   * Journey choices stored on the series: the art-style + effect prompt hint, the caption style,
   * the background-music presets and whether the first scene gets a motion clip.
   */
  private record JourneySettings(
      String styleHint,
      String captionStyle,
      List<String> musicPresets,
      boolean generateMusicWhenNoPreset,
      boolean animatedHook,
      String narrationVoice) {

    static final JourneySettings NONE = new JourneySettings("", "", List.of(), true, false, null);
  }

  private JourneySettings journeySettings(UUID seriesId) {
    return seriesRepository
        .findById(seriesId)
        .map(series ->
            new JourneySettings(
                JourneyCatalog.styleHint(series.visualStyle(), series.visualEffects()),
                series.captionStyle(),
                series.backgroundMusic(),
                series.generateMusicWhenNoPreset(),
                JourneyCatalog.animatedHook(series.visualEffects()),
                SpeechVoiceCatalog.canonicalStudioVoice(series.narrationVoice())))
        .orElse(JourneySettings.NONE);
  }

  /** Applies the series' caption style to the new project (word-by-word or a block per scene). */
  private void applyCaptionStyle(UUID actor, UUID userId, UUID projectId, JourneySettings journey) {
    if (journey.captionStyle().isBlank()) {
      return;
    }
    boolean wordByWord =
        JourneyCatalog.captionStyle(journey.captionStyle())
            .map(JourneyCatalog.CaptionStyle::wordByWord)
            .orElse(false);
    SubtitleStyle subtitleStyle =
        wordByWord ? SubtitleStyle.WORD_BY_WORD : SubtitleStyle.CAPTION_BLOCK;
    videoProjectService.updateSettings(
        actor,
        userId,
        projectId,
        new VideoProjectService.UpdateSettingsCommand(
            null,
            null,
            null,
            null,
            subtitleStyle.name(),
            journey.captionStyle(),
            null,
            null,
            false,
            null,
            false,
            null,
            null,
            null,
            null));
  }

  /**
   * Generates the scene visual: a motion clip for an animated hook, falling back to a still only
   * when the video route is known to be unavailable before a paid call. Both carry the series'
   * art-style and effect hint so the look stays consistent.
   */
  /**
   * Script-breakdown scene id per scene number for an approved script. The breakdown is derived
   * from the script body (so its ids are stable for a script), and it is what {@code
   * MediaGenerationService} resolves a scene prompt/style/duration from.
   */
  private Map<Integer, UUID> scriptSceneIds(UUID actor, UUID userId, UUID scriptId) {
    Map<Integer, UUID> ids = new java.util.HashMap<>();
    try {
      ScriptService.ScriptDetail detail = scriptService.get(actor, userId, scriptId);
      for (ScriptScene scriptScene : detail.scenes()) {
        ids.put(scriptScene.index(), scriptScene.id());
      }
    } catch (RuntimeException ignored) {
      // No readable breakdown: the scene media falls back to the project scene's own narration.
    }
    return ids;
  }

  private BackgroundJob generateSceneMedia(
      UUID actor,
      AutomationConfig config,
      UUID scriptId,
      VideoScene scene,
      UUID scriptSceneId,
      JourneySettings journey,
      boolean animatedHook,
      String imageKey,
      String clipKey) {
    UUID userId = config.userId();
    String style = journey.styleHint().isBlank() ? null : journey.styleHint();
    // Without a breakdown scene the prompt comes from the project scene itself, so the art style is
    // still applied through composeVisualPrompt.
    String prompt =
        scriptSceneId == null && !scene.narration().isBlank() ? scene.narration() : null;
    if (animatedHook) {
      try {
        BackgroundJob clipJob =
            mediaGenerationService.generateVideoClip(
                actor,
                userId,
                new MediaGenerationService.GenerateVideoClipCommand(
                    config.seriesId(),
                    scriptId,
                    scriptSceneId,
                    prompt,
                    style,
                    hookSeconds(scene),
                    null,
                    clipKey,
                    clipKey));
        requireSucceeded(clipJob, "MEDIA_GENERATION");
        return clipJob;
      } catch (ApplicationException exception) {
        if (!switch (exception.code()) {
          case "TASK_MODEL_NOT_CONFIGURED",
              "TASK_NOT_ROUTED",
              "MODEL_DISABLED",
              "PROVIDER_DISABLED",
              "CAPABILITY_NOT_SUPPORTED" ->
              true;
          default -> false;
        }) {
          throw exception;
        }
      }
    }
    BackgroundJob job =
        mediaGenerationService.generateImage(
            actor,
            userId,
            new MediaGenerationService.GenerateImageCommand(
                config.seriesId(),
                scriptId,
                scriptSceneId,
                prompt,
                style,
                null,
                null,
                imageKey,
                imageKey));
    requireSucceeded(job, "MEDIA_GENERATION");
    return job;
  }

  /** Length of the animated hook clip: at most five seconds, and never longer than the scene. */
  private static int hookSeconds(VideoScene scene) {
    int sceneSeconds = scene.durationSeconds() == null ? 5 : scene.durationSeconds().intValue();
    return Math.max(1, Math.min(5, sceneSeconds));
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
      VideoProjectService.ProjectDetail project,
      JourneySettings journey) {
    UUID userId = config.userId();
    UUID projectId = project.project().id();
    List<String> notices = new ArrayList<>();

    String narrationText = resolveNarrationText(actor, userId, scriptId, project.scenes());
    if (project.project().narrationTrackId() == null && !narrationText.isEmpty()) {
      try {
        BackgroundJob narrationJob =
            mediaGenerationService.generateNarration(
                actor,
                userId,
                new MediaGenerationService.GenerateNarrationCommand(
                    config.seriesId(),
                    scriptId,
                    null,
                    narrationText,
                    journey.narrationVoice(),
                    null,
                    key(run, "narration"),
                    key(run, "narration")));
        UUID narrationAssetId = requireSucceeded(narrationJob, "VOICE_GENERATION");
        videoProjectService.updateSettings(
            actor,
            userId,
            projectId,
            new VideoProjectService.UpdateSettingsCommand(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                narrationAssetId,
                false,
                null,
                null,
                null,
                null));
      } catch (ApplicationException exception) {
        notices.add("Voiceover skipped: " + exception.code());
      } catch (RuntimeException exception) {
        notices.add("Voiceover skipped: " + exception.getMessage());
      }
    }

    if (project.project().musicTrackId() == null
        && (!journey.musicPresets().isEmpty() || journey.generateMusicWhenNoPreset())) {
      int totalSeconds =
          project.scenes().stream()
              .map(VideoScene::durationSeconds)
              .reduce(BigDecimal.ZERO, BigDecimal::add)
              .intValue();
      int clampedSeconds = Math.max(3, Math.min(300, totalSeconds));
      try {
        BackgroundJob musicJob =
            requestMusicBed(
                run, config, actor, scriptId, journey, project.project().title(), clampedSeconds);
        UUID musicAssetId = requireSucceeded(musicJob, "MUSIC_GENERATION");
        videoProjectService.updateSettings(
            actor,
            userId,
            projectId,
            new VideoProjectService.UpdateSettingsCommand(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                musicAssetId,
                false,
                null,
                false,
                null,
                null,
                null,
                null));
      } catch (ApplicationException exception) {
        notices.add("Background music skipped: " + exception.code());
      } catch (RuntimeException exception) {
        notices.add("Background music skipped: " + exception.getMessage());
      }
    }

    return notices;
  }

  /**
   * Chooses the music bed. When the series picked journey background-music presets, one of those
   * bundled studio loops is attached (picked per run, no provider call, zero cost); without presets
   * Legacy series without presets retain their provider-generated fallback.
   */
  private BackgroundJob requestMusicBed(
      AutomationRun run,
      AutomationConfig config,
      UUID actor,
      UUID scriptId,
      JourneySettings journey,
      String title,
      int clampedSeconds) {
    List<String> presets = journey.musicPresets();
    if (!presets.isEmpty()) {
      String trackId = presets.get(Math.floorMod(run.id().hashCode(), presets.size()));
      try {
        return mediaGenerationService.generateStudioMusic(
            actor,
            config.userId(),
            new MediaGenerationService.StudioMusicCommand(
                config.seriesId(),
                scriptId,
                trackId,
                clampedSeconds,
                key(run, "music"),
                key(run, "music")));
      } catch (RuntimeException exception) {
        if (!journey.generateMusicWhenNoPreset()) {
          throw exception;
        }
      }
    }
    String musicPrompt = JourneyCatalog.musicPrompt(title, presets);
    return mediaGenerationService.generateMusic(
        actor,
        config.userId(),
        new MediaGenerationService.GenerateMusicCommand(
            config.seriesId(),
            scriptId,
            null,
            musicPrompt,
            null,
            clampedSeconds,
            key(run, "music"),
            key(run, "music")));
  }

  private String resolveNarrationText(
      UUID actor, UUID userId, UUID scriptId, List<VideoScene> scenes) {
    List<String> lines = List.of();
    try {
      ScriptService.ScriptDetail detail = scriptService.get(actor, userId, scriptId);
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

  /**
   * Creates one publishing job per configured destination after the render succeeded. The script
   * title doubles as the post title/caption so a published video carries meaningful text (YouTube
   * rejects an untitled upload).
   */
  private AutomationRun publish(
      AutomationRun run,
      AutomationConfig config,
      UUID actor,
      UUID scriptId,
      UUID projectId,
      String shareText,
      List<String> notices) {
    UUID userId = config.userId();
    String postText = shareText == null || shareText.isBlank() ? null : shareText.trim();
    boolean hasTargets = !config.destinations().isEmpty() || !config.socialAccountIds().isEmpty();
    if (!config.autoPublish() || !hasTargets) {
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
    List<SocialAccount> accounts = socialAccountService.list(actor, userId);
    Instant now = clock.instant();
    int scheduled = 0;
    if (!config.socialAccountIds().isEmpty()) {
      // Explicit account targets (chosen in the journey's "Connect Social Accounts" step).
      for (UUID accountId : config.socialAccountIds()) {
        Optional<SocialAccount> account =
            accounts.stream().filter(candidate -> candidate.id().equals(accountId)).findFirst();
        if (account.isEmpty() || !account.get().isConnected(now)) {
          String detail =
              account.isEmpty()
                  ? "Social account " + accountId + " is not connected to this user"
                  : "The " + account.get().accountName() + " authorization expired";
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
            userId,
            new PublishingJobService.CreatePublishingJobCommand(
                projectId,
                account.get().id(),
                now,
                postText,
                postText,
                null,
                requireApproval,
                key(run, "publish-account-" + accountId)));
        scheduled++;
      }
    } else {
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
            userId,
            new PublishingJobService.CreatePublishingJobCommand(
                projectId,
                account.get().id(),
                now,
                postText,
                postText,
                null,
                requireApproval,
                key(run, "publish-" + platform.name())));
        scheduled++;
      }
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

  private void requireRenderFinished(UUID userId, BackgroundJob job, String step) {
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
      current = jobService.get(userId, job.id());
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
            run.userId(),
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
          config.userId(),
          NotificationLevel.WARNING,
          "Automation paused: " + pauseTitle(note),
          truncate(note));
    } else {
      notificationService.notify(
          config.userId(), NotificationLevel.ERROR, "Automation run failed", truncate(note));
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
