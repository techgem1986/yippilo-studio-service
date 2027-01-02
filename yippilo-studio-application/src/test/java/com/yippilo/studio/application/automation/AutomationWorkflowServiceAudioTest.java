package com.yippilo.studio.application.automation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
import com.yippilo.studio.application.video.VideoProjectService;
import com.yippilo.studio.application.video.VideoRenderService;
import com.yippilo.studio.domain.automation.AutomationApprovalMode;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationFrequency;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.ApprovalMode;
import com.yippilo.studio.domain.content.Branding;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.Script;
import com.yippilo.studio.domain.content.ScriptScene;
import com.yippilo.studio.domain.content.ScriptStatus;
import com.yippilo.studio.domain.content.SeriesBudget;
import com.yippilo.studio.domain.content.SeriesMode;
import com.yippilo.studio.domain.content.SeriesSchedule;
import com.yippilo.studio.domain.content.Topic;
import com.yippilo.studio.domain.content.TopicStatus;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.jobs.JobStatus;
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

class AutomationWorkflowServiceAudioTest {

  private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID ACTOR_ID = UUID.randomUUID();
  private static final UUID SERIES_ID = UUID.randomUUID();
  private static final UUID CONFIG_ID = UUID.randomUUID();
  private static final UUID RUN_ID = UUID.randomUUID();
  private static final UUID TOPIC_ID = UUID.randomUUID();
  private static final UUID SCRIPT_ID = UUID.randomUUID();
  private static final UUID PROJECT_ID = UUID.randomUUID();
  private static final UUID SCENE_ID = UUID.randomUUID();
  private static final UUID IMAGE_ASSET_ID = UUID.randomUUID();
  private static final UUID NARRATION_ASSET_ID = UUID.randomUUID();
  private static final UUID MUSIC_ASSET_ID = UUID.randomUUID();

  private AutomationConfigRepository configRepository;
  private AutomationRunRepository runRepository;
  private AutomationAdmissionService admissionService;
  private TopicService topicService;
  private ScriptService scriptService;
  private VideoProjectService videoProjectService;
  private MediaGenerationService mediaGenerationService;
  private ContentSeriesRepository seriesRepository;
  private AutomationWorkflowService service;

  @BeforeEach
  void setUp() {
    configRepository = mock(AutomationConfigRepository.class);
    runRepository = mock(AutomationRunRepository.class);
    admissionService = mock(AutomationAdmissionService.class);
    topicService = mock(TopicService.class);
    scriptService = mock(ScriptService.class);
    videoProjectService = mock(VideoProjectService.class);
    mediaGenerationService = mock(MediaGenerationService.class);
    seriesRepository = mock(ContentSeriesRepository.class);
    service =
        new AutomationWorkflowService(
            configRepository,
            runRepository,
            admissionService,
            topicService,
            scriptService,
            seriesRepository,
            videoProjectService,
            mock(VideoRenderService.class),
            mediaGenerationService,
            mock(PublishingJobService.class),
            mock(SocialAccountService.class),
            mock(JobService.class),
            mock(NotificationService.class),
            mock(AuditPort.class),
            new TransactionRunner() {
              @Override
              public <T> T inTransaction(java.util.function.Supplier<T> work) {
                return work.get();
              }
            },
            Clock.fixed(NOW, ZoneOffset.UTC),
            new AutomationWorkflowService.Settings(5000, 50));

    AutomationConfig config =
        new AutomationConfig(
            CONFIG_ID,
            USER_ID,
            SERIES_ID,
            true,
            false,
            AutomationFrequency.DAILY,
            LocalTime.of(9, 0),
            List.of(),
            "UTC",
            List.of(),
            List.of(),
            false,
            AutomationApprovalMode.AUTOMATIC,
            AutomationApprovalMode.MANUAL,
            AutomationApprovalMode.MANUAL,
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
            "Short Title",
            "[SCENE 1]\nHello world narration.",
            1,
            ScriptStatus.APPROVED,
            4,
            2,
            Map.of(),
            NOW,
            NOW);
    ScriptScene scriptScene =
        new ScriptScene(SCENE_ID, 1, "Hello world narration.", "Visual prompt", 8);
    when(scriptService.get(ACTOR_ID, USER_ID, SCRIPT_ID))
        .thenReturn(new ScriptService.ScriptDetail(script, List.of(scriptScene), List.of()));

    VideoProject project =
        new VideoProject(
            PROJECT_ID,
            USER_ID,
            SERIES_ID,
            SCRIPT_ID,
            "Short Title",
            VideoProductionStatus.DRAFT,
            AspectRatio.PORTRAIT,
            VideoResolution.P1080,
            30,
            1,
            null,
            null,
            SubtitleStyle.CAPTION_BLOCK,
            "",
            false,
            ACTOR_ID,
            NOW,
            NOW);
    VideoScene scene =
        new VideoScene(
            SCENE_ID,
            PROJECT_ID,
            1,
            VisualType.IMAGE,
            null,
            new BigDecimal("8.0"),
            MotionEffect.SLOW_ZOOM_IN,
            TransitionKind.FADE,
            "Hello world narration.",
            "Hello world narration.",
            NOW,
            NOW);
    when(videoProjectService.createFromScript(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenReturn(new VideoProjectService.ProjectDetail(project, List.of(scene), List.of()));
    when(mediaGenerationService.generateImage(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenReturn(succeededJob("IMAGE_GENERATION", IMAGE_ASSET_ID));
  }

  @Test
  void generatesAndAttachesNarrationAndMusicTracks() {
    when(mediaGenerationService.generateNarration(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenReturn(succeededJob("VOICE_GENERATION", NARRATION_ASSET_ID));
    when(mediaGenerationService.generateMusic(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenReturn(succeededJob("MUSIC_GENERATION", MUSIC_ASSET_ID));

    AutomationRun finished = service.executeRun(RUN_ID);

    assertThat(finished.outcome()).isEqualTo(RunOutcome.SUCCEEDED);
    assertThat(finished.stage()).isEqualTo(AutomationStage.VIDEO_APPROVAL);
    assertThat(finished.note()).doesNotContain("skipped");

    ArgumentCaptor<VideoProjectService.UpdateSettingsCommand> settings =
        ArgumentCaptor.forClass(VideoProjectService.UpdateSettingsCommand.class);
    verify(videoProjectService, org.mockito.Mockito.times(2))
        .updateSettings(eq(ACTOR_ID), eq(USER_ID), eq(PROJECT_ID), settings.capture());
    assertThat(settings.getAllValues().get(0).narrationTrackId()).isEqualTo(NARRATION_ASSET_ID);
    assertThat(settings.getAllValues().get(1).musicTrackId()).isEqualTo(MUSIC_ASSET_ID);
  }

  @Test
  void skipsAudioGracefullyAndRecordsNoticesWhenRoutesAreUnavailable() {
    when(mediaGenerationService.generateNarration(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenThrow(ApplicationException.validation("TASK_NOT_ROUTED", "No voice route"));
    when(mediaGenerationService.generateMusic(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenThrow(ApplicationException.validation("TASK_NOT_ROUTED", "No music route"));

    AutomationRun finished = service.executeRun(RUN_ID);

    assertThat(finished.outcome()).isEqualTo(RunOutcome.SUCCEEDED);
    assertThat(finished.stage()).isEqualTo(AutomationStage.VIDEO_APPROVAL);
    assertThat(finished.note())
        .contains("Voiceover skipped: TASK_NOT_ROUTED")
        .contains("Background music skipped: TASK_NOT_ROUTED");
    verify(videoProjectService, never())
        .updateSettings(eq(ACTOR_ID), eq(USER_ID), eq(PROJECT_ID), any());
  }

  @Test
  void newSeriesWithoutPresetDoesNotGeneratePaidMusic() {
    when(seriesRepository.findById(SERIES_ID)).thenReturn(Optional.of(series(false, List.of())));
    when(mediaGenerationService.generateNarration(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenReturn(succeededJob("VOICE_GENERATION", NARRATION_ASSET_ID));

    service.executeRun(RUN_ID);

    verify(mediaGenerationService, never()).generateMusic(any(), any(), any());
    verify(mediaGenerationService, never()).generateStudioMusic(any(), any(), any());
  }

  @Test
  void unavailablePresetDoesNotFallBackToPaidMusicForNewSeries() {
    when(seriesRepository.findById(SERIES_ID))
        .thenReturn(Optional.of(series(false, List.of("creepy-melody"))));
    when(mediaGenerationService.generateStudioMusic(eq(ACTOR_ID), eq(USER_ID), any()))
        .thenThrow(ApplicationException.validation("MUSIC_UNAVAILABLE", "Unavailable"));

    AutomationRun finished = service.executeRun(RUN_ID);

    verify(mediaGenerationService, never()).generateMusic(any(), any(), any());
    assertThat(finished.note()).contains("Background music skipped: MUSIC_UNAVAILABLE");
  }

  private static ContentSeries series(boolean legacyFallback, List<String> presets) {
    return new ContentSeries(
        SERIES_ID, USER_ID, "Series", null, "Niche", "English", "Calm", "Everyone", 30,
        AspectRatio.PORTRAIT, "Cinematic", "", presets, "", List.of(), true,
        ApprovalMode.FULLY_AUTOMATED, SeriesSchedule.defaultSchedule(),
        SeriesBudget.defaultBudget(), NOW, NOW, SeriesMode.SERIES, Branding.NONE, legacyFallback);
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
