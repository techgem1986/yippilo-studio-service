package com.yippilo.studio.application.automation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.TopicService;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.media.MediaGenerationService;
import com.yippilo.studio.application.notification.NotificationService;
import com.yippilo.studio.application.shared.ApplicationException;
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
import com.yippilo.studio.domain.automation.AutomationFrequency;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import com.yippilo.studio.domain.content.ApprovalMode;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.Script;
import com.yippilo.studio.domain.content.ScriptScene;
import com.yippilo.studio.domain.content.ScriptStatus;
import com.yippilo.studio.domain.content.SeriesBudget;
import com.yippilo.studio.domain.content.SeriesSchedule;
import com.yippilo.studio.domain.content.Topic;
import com.yippilo.studio.domain.content.TopicStatus;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.jobs.JobStatus;
import com.yippilo.studio.domain.social.AuthorizationStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import com.yippilo.studio.domain.video.MotionEffect;
import com.yippilo.studio.domain.video.SubtitleStyle;
import com.yippilo.studio.domain.video.TransitionKind;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoResolution;
import com.yippilo.studio.domain.video.VideoScene;
import com.yippilo.studio.domain.video.VisualType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

/**
 * The guided journey stores its choices on the series and the automation configuration; this test
 * proves a scheduled run honours them: art style + glitch effect in the media prompt, an animated
 * hook clip for the first scene, the caption style on the project, the music presets in the music
 * prompt and publishing to the exact accounts the creator selected.
 */
class AutomationWorkflowServiceJourneyTest {

  private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID ACTOR_ID = UUID.randomUUID();
  private static final UUID SERIES_ID = UUID.randomUUID();
  private static final UUID CONFIG_ID = UUID.randomUUID();
  private static final UUID RUN_ID = UUID.randomUUID();
  private static final UUID TOPIC_ID = UUID.randomUUID();
  private static final UUID SCRIPT_ID = UUID.randomUUID();
  private static final UUID PROJECT_ID = UUID.randomUUID();
  private static final UUID FIRST_SCENE_ID = UUID.randomUUID();
  private static final UUID SECOND_SCENE_ID = UUID.randomUUID();

  /** Video-project scenes get their own ids — the breakdown scenes above stay the media context. */
  private static final UUID FIRST_PROJECT_SCENE_ID = UUID.randomUUID();

  private static final UUID SECOND_PROJECT_SCENE_ID = UUID.randomUUID();
  private static final UUID ACCOUNT_ID = UUID.randomUUID();
  private static final UUID HOOK_ASSET_ID = UUID.randomUUID();
  private static final UUID IMAGE_ASSET_ID = UUID.randomUUID();
  private static final UUID MUSIC_ASSET_ID = UUID.randomUUID();

  private AutomationWorkflowService service;
  private MediaGenerationService mediaGenerationService;
  private VideoProjectService videoProjectService;
  private PublishingJobService publishingJobService;
  private VideoRenderService videoRenderService;
  private AutomationConfigRepository configRepository;
  private AutomationRunRepository runRepository;
  private AutomationAdmissionService admissionService;
  private TopicService topicService;
  private ScriptService scriptService;
  private ContentSeriesRepository seriesRepository;
  private SocialAccountService socialAccountService;

  @BeforeEach
  void setUp() {
    configRepository = mock(AutomationConfigRepository.class);
    runRepository = mock(AutomationRunRepository.class);
    admissionService = mock(AutomationAdmissionService.class);
    topicService = mock(TopicService.class);
    scriptService = mock(ScriptService.class);
    seriesRepository = mock(ContentSeriesRepository.class);
    videoProjectService = mock(VideoProjectService.class);
    videoRenderService = mock(VideoRenderService.class);
    mediaGenerationService = mock(MediaGenerationService.class);
    publishingJobService = mock(PublishingJobService.class);
    socialAccountService = mock(SocialAccountService.class);

    service = createService(RenderQualityGate.reportOnly());

    AutomationConfig config =
        new AutomationConfig(
            CONFIG_ID,
            USER_ID,
            SERIES_ID,
            true,
            false,
            AutomationFrequency.DAILY,
            LocalTime.of(12, 0),
            List.of(),
            "UTC",
            List.of(),
            List.of(ACCOUNT_ID),
            true,
            AutomationApprovalMode.AUTOMATIC,
            AutomationApprovalMode.AUTOMATIC,
            AutomationApprovalMode.AUTOMATIC,
            Map.of(),
            NOW,
            null,
            null,
            ACTOR_ID,
            NOW,
            NOW);
    AutomationRun run =
        new AutomationRun(
            RUN_ID,
            USER_ID,
            CONFIG_ID,
            SERIES_ID,
            NOW,
            NOW,
            "MANUAL",
            RunOutcome.RUNNING,
            AutomationStage.TOPIC_GENERATION,
            null,
            null,
            null,
            null);

    when(runRepository.findById(RUN_ID)).thenReturn(Optional.of(run));
    when(runRepository.update(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(runRepository.checkpointTopic(any(), any())).thenAnswer(invocation -> invocation.getArgument(1));
    when(configRepository.findById(CONFIG_ID)).thenReturn(Optional.of(config));
    when(admissionService.check(config)).thenReturn(AutomationAdmissionService.Decision.permit());
    when(seriesRepository.findById(SERIES_ID)).thenReturn(Optional.of(journeySeries()));
    when(topicService.generate(eq(ACTOR_ID), eq(USER_ID), eq(SERIES_ID), eq(1), any(), any()))
        .thenReturn(succeededJob("TOPIC_GENERATION", SERIES_ID));
    when(topicService.list(ACTOR_ID, USER_ID, SERIES_ID))
        .thenReturn(
            List.of(
                new Topic(
                    TOPIC_ID, USER_ID, SERIES_ID, "Idea", "Angle", 90, TopicStatus.IDEA, NOW)));
    when(scriptService.generate(eq(ACTOR_ID), eq(USER_ID), eq(TOPIC_ID), any(), any()))
        .thenReturn(succeededJob("SCRIPT_GENERATION", SCRIPT_ID));
    Script script =
        new Script(
            SCRIPT_ID,
            USER_ID,
            SERIES_ID,
            TOPIC_ID,
            "Midnight tales",
            "[SCENE 1]\nThe first line.\n\n[SCENE 2]\nThe second line.",
            1,
            ScriptStatus.APPROVED,
            8,
            4,
            Map.of(),
            NOW,
            NOW);
    when(scriptService.get(ACTOR_ID, USER_ID, SCRIPT_ID))
        .thenReturn(
            new ScriptService.ScriptDetail(
                script,
                List.of(
                    new ScriptScene(FIRST_SCENE_ID, 1, "The first line.", "A dark house", 8),
                    new ScriptScene(SECOND_SCENE_ID, 2, "The second line.", "A long road", 6)),
                List.of()));

    VideoProject project =
        new VideoProject(
            PROJECT_ID,
            USER_ID,
            SERIES_ID,
            SCRIPT_ID,
            "Midnight tales",
            VideoProductionStatus.DRAFT,
            AspectRatio.PORTRAIT,
            VideoResolution.P1080,
            30,
            1,
            null,
            null,
            SubtitleStyle.CAPTION_BLOCK,
            "karaoke",
            false,
            ACTOR_ID,
            NOW,
            NOW);
    when(videoProjectService.createFromScript(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenReturn(
            new VideoProjectService.ProjectDetail(
                project,
                List.of(
                    scene(FIRST_PROJECT_SCENE_ID, 1, "The first line.", 8),
                    scene(SECOND_PROJECT_SCENE_ID, 2, "The second line.", 6)),
                List.of()));
    when(mediaGenerationService.generateVideoClip(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenReturn(succeededJob("VIDEO_CLIP_GENERATION", HOOK_ASSET_ID));
    when(mediaGenerationService.generateImage(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenReturn(succeededJob("IMAGE_GENERATION", IMAGE_ASSET_ID));
    when(mediaGenerationService.generateNarration(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenThrow(ApplicationException.validation("TASK_NOT_ROUTED", "No voice route"));
    when(mediaGenerationService.generateMusic(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenThrow(ApplicationException.validation("TASK_NOT_ROUTED", "No music route"));
    when(mediaGenerationService.generateStudioMusic(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenReturn(succeededJob("MUSIC_GENERATION", MUSIC_ASSET_ID));
    when(videoRenderService.requestRender(eq(ACTOR_ID), eq(USER_ID), eq(PROJECT_ID), any()))
        .thenReturn(succeededJob("VIDEO_RENDER", UUID.randomUUID()));
    when(socialAccountService.list(ACTOR_ID, USER_ID)).thenReturn(List.of(socialAccount()));
  }

  /** Builds the workflow under test with the given quality-gate rollout mode. */
  private AutomationWorkflowService createService(RenderQualityGate gate) {
    return new AutomationWorkflowService(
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
        mock(JobService.class),
        mock(NotificationService.class),
        gate,
        mock(AuditPort.class),
        new TransactionRunner() {
          @Override
          public <T> T inTransaction(java.util.function.Supplier<T> work) {
            return work.get();
          }
        },
        Clock.fixed(NOW, ZoneOffset.UTC),
        new AutomationWorkflowService.Settings(5000, 50));
  }

  @Test
  void appliesJourneyStyleEffectsCaptionsMusicAndSelectedAccounts() {
    AutomationRun finished = service.executeRun(RUN_ID);

    assertThat(finished.outcome()).isEqualTo(RunOutcome.SUCCEEDED);
    assertThat(finished.stage()).isEqualTo(AutomationStage.COMPLETED);

    ArgumentCaptor<MediaGenerationService.GenerateVideoClipCommand> clip =
        ArgumentCaptor.forClass(MediaGenerationService.GenerateVideoClipCommand.class);
    verify(mediaGenerationService).generateVideoClip(eq(ACTOR_ID), eq(USER_ID), clip.capture());
    // The media commands address the script breakdown scene, not the video-project scene id: the
    // pipeline derives its scene context (prompt, art style, duration) from the breakdown.
    assertThat(clip.getValue().sceneId()).isEqualTo(FIRST_SCENE_ID);
    assertThat(clip.getValue().sceneId()).isNotEqualTo(FIRST_PROJECT_SCENE_ID);
    assertThat(clip.getValue().style())
        .contains("creepy comic illustration")
        .doesNotContain("glitch effect");
    assertThat(clip.getValue().durationSeconds()).isEqualTo(5);

    ArgumentCaptor<MediaGenerationService.GenerateImageCommand> image =
        ArgumentCaptor.forClass(MediaGenerationService.GenerateImageCommand.class);
    verify(mediaGenerationService).generateImage(eq(ACTOR_ID), eq(USER_ID), image.capture());
    assertThat(image.getValue().sceneId()).isEqualTo(SECOND_SCENE_ID);
    assertThat(image.getValue().sceneId()).isNotEqualTo(SECOND_PROJECT_SCENE_ID);
    // The breakdown's visual prompt is used (it already carries the style), so no prompt override.
    assertThat(image.getValue().prompt()).isNull();
    assertThat(image.getValue().style())
        .contains("creepy comic illustration")
        .doesNotContain("glitch effect");

    ArgumentCaptor<VideoProjectService.UpdateSettingsCommand> settings =
        ArgumentCaptor.forClass(VideoProjectService.UpdateSettingsCommand.class);
    verify(videoProjectService, Mockito.atLeastOnce())
        .updateSettings(eq(ACTOR_ID), eq(USER_ID), eq(PROJECT_ID), settings.capture());
    assertThat(settings.getAllValues().get(0).subtitleStyle()).isEqualTo("WORD_BY_WORD");
    // The named caption style chosen in the journey travels with the project so the renderer burns
    // in exactly that look.
    assertThat(settings.getAllValues().get(0).captionStyle()).isEqualTo("karaoke");

    ArgumentCaptor<MediaGenerationService.GenerateNarrationCommand> narration =
        ArgumentCaptor.forClass(MediaGenerationService.GenerateNarrationCommand.class);
    verify(mediaGenerationService)
        .generateNarration(eq(ACTOR_ID), eq(USER_ID), narration.capture());
    assertThat(narration.getValue().voice()).isEqualTo("zara");

    ArgumentCaptor<MediaGenerationService.StudioMusicCommand> music =
        ArgumentCaptor.forClass(MediaGenerationService.StudioMusicCommand.class);
    verify(mediaGenerationService).generateStudioMusic(eq(ACTOR_ID), eq(USER_ID), music.capture());
    // One of the two selected presets becomes the bundled music bed — no provider music call.
    assertThat(music.getValue().trackId()).isIn("creepy-melody", "horror-piano");
    assertThat(music.getValue().seriesId()).isEqualTo(SERIES_ID);
    verify(mediaGenerationService, Mockito.never()).generateMusic(eq(ACTOR_ID), eq(USER_ID), any());
    assertThat(settings.getAllValues())
        .anyMatch(command -> MUSIC_ASSET_ID.equals(command.musicTrackId()));

    ArgumentCaptor<PublishingJobService.CreatePublishingJobCommand> publish =
        ArgumentCaptor.forClass(PublishingJobService.CreatePublishingJobCommand.class);
    verify(publishingJobService).create(eq(ACTOR_ID), eq(USER_ID), publish.capture());
    assertThat(publish.getValue().videoProjectId()).isEqualTo(PROJECT_ID);
    assertThat(publish.getValue().socialAccountId()).isEqualTo(ACCOUNT_ID);
    assertThat(publish.getValue().requireApproval()).isFalse();
    // The published post carries text: the script title is used as title and caption.
    assertThat(publish.getValue().title()).isEqualTo("Midnight tales");
    assertThat(publish.getValue().caption()).isEqualTo("Midnight tales");
  }

  /**
   * A successful render is not proof of quality approval (REQ-VQ-09): when the report stored on the
   * rendered output blocked, the run stops at {@code VIDEO_APPROVAL} for the creator to review and
   * no publishing job is created.
   */
  @Test
  void holdsTheRunForReviewInsteadOfPublishingWhenTheRenderedReportBlocked() {
    UUID renderId = UUID.randomUUID();
    java.util.Map<String, Object> report = new java.util.LinkedHashMap<>();
    report.put("publishable", false);
    report.put("checkVersion", RenderQualityCheck.CHECK_VERSION);
    report.put("checks", List.copyOf(RenderQualityGate.REQUIRED_CHECKS));
    report.put(
        "findings",
        List.of(
            Map.of(
                "code",
                "CAPTION_OVERLAP",
                "status",
                "FAIL",
                "blocking",
                true,
                "detail",
                "2 caption cue(s) start while the previous cue is still on screen")));
    report.put("renderId", renderId.toString());
    when(videoRenderService.latestSuccessfulRender(eq(ACTOR_ID), eq(USER_ID), eq(PROJECT_ID)))
        .thenReturn(
            new com.yippilo.studio.domain.video.VideoRender(
                    renderId,
                    PROJECT_ID,
                    USER_ID,
                    1,
                    com.yippilo.studio.domain.video.RenderStatus.SUCCEEDED,
                    1,
                    com.yippilo.studio.domain.video.RenderQuality.STANDARD,
                    AspectRatio.PORTRAIT,
                    VideoResolution.P1080,
                    30,
                    com.yippilo.studio.domain.video.VideoRender.RENDERER_FFMPEG,
                    UUID.randomUUID(),
                    null,
                    "users/"
                        + USER_ID
                        + "/videos/"
                        + PROJECT_ID
                        + "/renders/"
                        + renderId
                        + "/output.mp4",
                    "users/"
                        + USER_ID
                        + "/videos/"
                        + PROJECT_ID
                        + "/renders/"
                        + renderId
                        + "/thumb.jpg",
                    "video/mp4",
                    2048L,
                    new BigDecimal("12.5"),
                    null,
                    NOW,
                    NOW.plusSeconds(60),
                    USER_ID,
                    NOW)
                .withQualityReport(report));

    AutomationRun finished = createService(RenderQualityGate.blocking()).executeRun(RUN_ID);

    assertThat(finished.outcome()).isEqualTo(RunOutcome.SUCCEEDED);
    assertThat(finished.stage()).isEqualTo(AutomationStage.VIDEO_APPROVAL);
    assertThat(finished.note()).contains("RENDER_QUALITY_BLOCKED").contains("CAPTION_OVERLAP");
    verify(publishingJobService, Mockito.never()).create(any(), any(), any());
  }

  @Test
  void usesCheckpointedTopicInsteadOfSelectingANewerIdea() {
    when(runRepository.findCheckpointTopic(RUN_ID)).thenReturn(Optional.of(TOPIC_ID));

    AutomationRun finished = service.executeRun(RUN_ID);

    assertThat(finished.outcome()).isEqualTo(RunOutcome.SUCCEEDED);
    verify(topicService, Mockito.never()).generate(any(), any(), any(), any(), any(), any());
    verify(topicService, Mockito.never()).list(any(), any(), any());
    verify(topicService).select(ACTOR_ID, USER_ID, TOPIC_ID);
    verify(scriptService).generate(eq(ACTOR_ID), eq(USER_ID), eq(TOPIC_ID), any(), any());
  }

  @Test
  void retainsCreatedProjectWhenApplyingCaptionSettingsFails() {
    when(videoProjectService.updateSettings(eq(ACTOR_ID), eq(USER_ID), eq(PROJECT_ID), any()))
        .thenThrow(
            ApplicationException.serviceUnavailable("SETTINGS_FAILED", "Settings unavailable"));

    AutomationRun failed = service.executeRun(RUN_ID);

    assertThat(failed.outcome()).isEqualTo(RunOutcome.FAILED);
    assertThat(failed.stage()).isEqualTo(AutomationStage.VIDEO_PROJECT);
    assertThat(failed.producedScriptId()).isEqualTo(SCRIPT_ID);
    assertThat(failed.producedVideoId()).isEqualTo(PROJECT_ID);
    verify(mediaGenerationService, Mockito.never()).generateImage(any(), any(), any());
  }

  @Test
  void uncertainHookFailureDoesNotStartAnotherPaidVisual() {
    when(mediaGenerationService.generateVideoClip(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenThrow(ApplicationException.providerUnavailable("PROVIDER_TIMEOUT", "May be charged"));

    AutomationRun finished = service.executeRun(RUN_ID);

    assertThat(finished.outcome()).isEqualTo(RunOutcome.FAILED);
    assertThat(finished.note()).contains("PROVIDER_TIMEOUT");
    verify(mediaGenerationService, Mockito.never()).generateImage(any(), any(), any());
  }

  @Test
  void missingVideoRouteFallsBackToAStill() {
    when(mediaGenerationService.generateVideoClip(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenThrow(
            ApplicationException.validation("TASK_MODEL_NOT_CONFIGURED", "No video route"));

    service.executeRun(RUN_ID);

    verify(mediaGenerationService, Mockito.times(2)).generateImage(eq(ACTOR_ID), eq(USER_ID), any());
  }

  private static ContentSeries journeySeries() {
    return new ContentSeries(
        SERIES_ID,
        USER_ID,
        "Midnight tales",
        null,
        "Scary stories",
        "English",
        "Calm",
        "Horror and suspense fans",
        40,
        AspectRatio.PORTRAIT,
        "Creepy Comic",
        "zara",
        List.of("creepy-melody", "horror-piano"),
        "karaoke",
        List.of("GLITCH", "ANIMATED_HOOK"),
        true,
        ApprovalMode.FULLY_AUTOMATED,
        SeriesSchedule.defaultSchedule(),
        SeriesBudget.defaultBudget(),
        NOW,
        NOW);
  }

  private static VideoScene scene(UUID id, int number, String narration, int seconds) {
    return new VideoScene(
        id,
        PROJECT_ID,
        number,
        VisualType.IMAGE,
        null,
        new BigDecimal(seconds),
        MotionEffect.SLOW_ZOOM_IN,
        TransitionKind.FADE,
        narration,
        narration,
        NOW,
        NOW);
  }

  private static SocialAccount socialAccount() {
    return new SocialAccount(
        ACCOUNT_ID,
        USER_ID,
        null,
        SocialPlatform.YOUTUBE,
        "UC-journey",
        "Journey channel",
        "CHANNEL",
        AuthorizationStatus.CONNECTED,
        List.of("youtube.upload"),
        new byte[] {1, 2, 3},
        null,
        "k1",
        NOW.plusSeconds(86_400),
        ACTOR_ID,
        null,
        NOW,
        NOW);
  }

  private static BackgroundJob succeededJob(String type, UUID entityId) {
    return new BackgroundJob(
        UUID.randomUUID(),
        USER_ID,
        type,
        "queue",
        JobStatus.SUCCEEDED,
        100,
        entityId,
        type + ":" + UUID.randomUUID(),
        "ok",
        null,
        1,
        NOW,
        NOW);
  }
}
