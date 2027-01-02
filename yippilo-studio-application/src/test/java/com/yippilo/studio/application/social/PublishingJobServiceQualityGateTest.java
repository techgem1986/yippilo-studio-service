package com.yippilo.studio.application.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.EngagementRepository;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.application.social.port.PublishingAttemptRepository;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.social.port.SocialPublishingProvider;
import com.yippilo.studio.application.video.RenderQualityCheck;
import com.yippilo.studio.application.video.RenderQualityGate;
import com.yippilo.studio.application.video.port.QualityOverrideRepository;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.social.ApprovalStatus;
import com.yippilo.studio.domain.social.AuthorizationStatus;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.PublishingAttempt;
import com.yippilo.studio.domain.social.PublishingStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import com.yippilo.studio.domain.video.RenderQuality;
import com.yippilo.studio.domain.video.RenderStatus;
import com.yippilo.studio.domain.video.SubtitleStyle;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoResolution;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A successful render is not proof of quality approval: the quality report stored on exactly that
 * render decides whether a publishing job may be created and whether the upload may go ahead
 * (REQ-VQ-09, FR-VID-015).
 */
class PublishingJobServiceQualityGateTest {

  private static final Instant NOW = Instant.parse("2027-01-01T09:00:00Z");
  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID PROJECT_ID = UUID.randomUUID();
  private static final UUID ACCOUNT_ID = UUID.randomUUID();
  private static final UUID RENDER_ID = UUID.randomUUID();
  private static final UUID JOB_ID = UUID.randomUUID();

  private PublishingJobRepository jobRepository;
  private PublishingAttemptRepository attemptRepository;
  private SocialAccountRepository accountRepository;
  private VideoProjectRepository projectRepository;
  private VideoRenderRepository renderRepository;
  private SocialAccountService accountService;
  private MediaDeliveryService mediaDeliveryService;
  private AuditPort auditPort;
  private IdGenerator idGenerator;
  private QualityOverrideRepository qualityOverrides;

  @BeforeEach
  void setUp() {
    jobRepository = mock(PublishingJobRepository.class);
    attemptRepository = mock(PublishingAttemptRepository.class);
    accountRepository = mock(SocialAccountRepository.class);
    projectRepository = mock(VideoProjectRepository.class);
    renderRepository = mock(VideoRenderRepository.class);
    accountService = mock(SocialAccountService.class);
    mediaDeliveryService = mock(MediaDeliveryService.class);
    auditPort = mock(AuditPort.class);
    idGenerator = mock(IdGenerator.class);
    qualityOverrides = mock(QualityOverrideRepository.class);
    when(idGenerator.nextId()).thenReturn(JOB_ID);

    when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account()));
    when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(project()));
    when(jobRepository.findById(JOB_ID)).thenReturn(Optional.of(job()));
    when(jobRepository.findByIdForUpdate(JOB_ID)).thenReturn(Optional.of(job()));
    when(renderRepository.findLatestSucceeded(PROJECT_ID))
        .thenReturn(Optional.of(render(failingReport())));
  }

  private static SocialAccount account() {
    return new SocialAccount(
        ACCOUNT_ID,
        USER_ID,
        null,
        SocialPlatform.YOUTUBE,
        "channel-1",
        "Midnight tales",
        "CHANNEL",
        AuthorizationStatus.CONNECTED,
        List.of("youtube.upload"),
        new byte[] {1},
        new byte[] {2},
        "v1",
        NOW.plusSeconds(86_400),
        USER_ID,
        null,
        NOW,
        NOW);
  }

  private static VideoProject project() {
    return new VideoProject(
        PROJECT_ID,
        USER_ID,
        null,
        null,
        "Midnight tales",
        VideoProductionStatus.READY,
        AspectRatio.PORTRAIT,
        VideoResolution.P1080,
        30,
        1,
        null,
        null,
        SubtitleStyle.WORD_BY_WORD,
        "karaoke",
        false,
        USER_ID,
        NOW,
        NOW);
  }

  private static Map<String, Object> failingReport() {
    Map<String, Object> report = new LinkedHashMap<>();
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
    report.put("renderId", RENDER_ID.toString());
    return report;
  }

  private static VideoRender render(Map<String, Object> report) {
    String prefix = "users/" + USER_ID + "/videos/" + PROJECT_ID + "/renders/" + RENDER_ID + "/";
    return new VideoRender(
            RENDER_ID,
            PROJECT_ID,
            USER_ID,
            1,
            RenderStatus.SUCCEEDED,
            1,
            RenderQuality.STANDARD,
            AspectRatio.PORTRAIT,
            VideoResolution.P1080,
            30,
            VideoRender.RENDERER_FFMPEG,
            UUID.randomUUID(),
            null,
            prefix + "output.mp4",
            prefix + "thumbnail.jpg",
            "video/mp4",
            2048L,
            new BigDecimal("12.5"),
            null,
            NOW,
            NOW.plusSeconds(60),
            USER_ID,
            NOW)
        .withQualityReport(report);
  }

  private static PublishingJob job() {
    return new PublishingJob(
        JOB_ID,
        USER_ID,
        PROJECT_ID,
        ACCOUNT_ID,
        SocialPlatform.YOUTUBE,
        NOW.minusSeconds(60),
        PublishingStatus.SCHEDULED,
        ApprovalStatus.NOT_REQUIRED,
        null,
        0,
        null,
        "Midnight tales",
        "Midnight tales",
        null,
        null,
        null,
        USER_ID,
        NOW.minusSeconds(300),
        NOW.minusSeconds(300));
  }

  private static PublishingJob failedJob() {
    return job().failed("Upload failed", NOW);
  }

  @Test
  void marksTheUploadBoundaryBeforeCallingTheProvider() {
    SocialPublishingProvider provider = mock(SocialPublishingProvider.class);
    when(provider.platform()).thenReturn(SocialPlatform.YOUTUBE);
    when(provider.beginUpload(any(), any())).thenThrow(new RuntimeException("connection lost"));
    PublishingJob inFlight = job().withStatus(PublishingStatus.PUBLISHING, NOW);
    when(jobRepository.findByIdForUpdate(JOB_ID))
        .thenReturn(Optional.of(job()), Optional.of(inFlight), Optional.of(inFlight));
    when(accountService.ensureUsable(any())).thenReturn(account());
    when(accountService.accessToken(any())).thenReturn("token");
    when(mediaDeliveryService.deliverReachable(any(), any(), any()))
        .thenReturn(new MediaDeliveryPort.DeliveredMedia("https://example.invalid/video", "TEST",
            NOW.plusSeconds(60), null, "object"));

    PublishingJobService.PublishOutcome result =
        service(RenderQualityGate.reportOnly(), List.of(provider)).publishJob(JOB_ID);

    assertThat(result.job().status()).isEqualTo(PublishingStatus.FAILED);
    org.mockito.InOrder order = org.mockito.Mockito.inOrder(jobRepository, provider);
    order.verify(jobRepository).updateUploadOutcome(JOB_ID, "UPLOAD_STARTED");
    order.verify(provider).beginUpload(any(), any());
  }

  @Test
  void allowsRetryOnlyAfterAClearRefusalFromThePlatform() {
    SocialPublishingProvider provider = mock(SocialPublishingProvider.class);
    when(provider.platform()).thenReturn(SocialPlatform.YOUTUBE);
    when(provider.upload(any(), any(), any(), any()))
        .thenThrow(new SocialPublishingProvider.PublishingProviderException(
            "PUBLISHER_INVALID_REQUEST", false, false, "HTTP 400"));
    PublishingJob inFlight = job().withStatus(PublishingStatus.PUBLISHING, NOW);
    when(jobRepository.findByIdForUpdate(JOB_ID))
        .thenReturn(Optional.of(job()), Optional.of(inFlight), Optional.of(inFlight));
    when(accountService.ensureUsable(any())).thenReturn(account());
    when(accountService.accessToken(any())).thenReturn("token");
    when(mediaDeliveryService.deliverReachable(any(), any(), any()))
        .thenReturn(new MediaDeliveryPort.DeliveredMedia("https://example.invalid/video", "TEST",
            NOW.plusSeconds(60), null, "object"));

    service(RenderQualityGate.reportOnly(), List.of(provider)).publishJob(JOB_ID);

    verify(jobRepository).updateUploadOutcome(JOB_ID, "NOT_PUBLISHED");
  }

  @Test
  void doesNotStartALegacyScheduledJobWithUnreconciledAttempts() {
    when(attemptRepository.listByJob(JOB_ID)).thenReturn(List.of(
        new PublishingAttempt(UUID.randomUUID(), JOB_ID, 1, "FAILED", null, "Unknown", NOW, NOW)));

    service(RenderQualityGate.reportOnly()).publishJob(JOB_ID);

    org.mockito.ArgumentCaptor<PublishingJob> updated = org.mockito.ArgumentCaptor.forClass(PublishingJob.class);
    verify(jobRepository).update(updated.capture());
    assertThat(updated.getValue().status()).isEqualTo(PublishingStatus.FAILED);
    assertThat(updated.getValue().lastError()).contains("PUBLISHING_OUTCOME_UNCERTAIN");
    verify(jobRepository, never()).updateUploadOutcome(any(), any());
  }

  @Test
  void doesNotStartAScheduledJobWithAnUncertainUpload() {
    when(jobRepository.uploadOutcome(JOB_ID)).thenReturn(Optional.of("UPLOAD_STARTED"));

    service(RenderQualityGate.reportOnly()).publishJob(JOB_ID);

    verify(jobRepository).update(argThat(updated -> updated.status() == PublishingStatus.FAILED));
    verify(jobRepository, never()).updateUploadOutcome(JOB_ID, "PRE_UPLOAD");
    verify(attemptRepository, never()).insert(any());
  }

  @Test
  void blocksRetryWhenUploadOutcomeIsUnknown() {
    PublishingJob failed = failedJob();
    when(jobRepository.findById(JOB_ID)).thenReturn(Optional.of(failed));
    when(jobRepository.findByIdForUpdate(JOB_ID)).thenReturn(Optional.of(failed));
    when(accountService.ensureUsable(any())).thenReturn(account());
    when(jobRepository.uploadOutcome(JOB_ID)).thenReturn(Optional.of("UPLOAD_STARTED"));
    PublishingJobService service = service(RenderQualityGate.reportOnly());

    assertThatThrownBy(() -> service.retry(USER_ID, USER_ID, JOB_ID))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("PUBLISHING_OUTCOME_UNCERTAIN"));
    verify(jobRepository, never()).update(any());
  }

  @Test
  void retriesOnlyAFailureKnownToPrecedeUpload() {
    PublishingJob failed = failedJob();
    when(jobRepository.findById(JOB_ID)).thenReturn(Optional.of(failed));
    when(jobRepository.findByIdForUpdate(JOB_ID)).thenReturn(Optional.of(failed));
    when(accountService.ensureUsable(any())).thenReturn(account());
    when(jobRepository.uploadOutcome(JOB_ID)).thenReturn(Optional.of("PRE_UPLOAD"));
    PublishingJob retried = service(RenderQualityGate.reportOnly()).retry(USER_ID, USER_ID, JOB_ID);

    assertThat(retried.status()).isEqualTo(PublishingStatus.SCHEDULED);
    assertThat(retried.retryCount()).isEqualTo(1);
    verify(jobRepository).update(retried);
  }

  @Test
  void legacyFailureWithoutCheckpointIsNotRetried() {
    PublishingJob failed = failedJob();
    when(jobRepository.findById(JOB_ID)).thenReturn(Optional.of(failed));
    when(jobRepository.findByIdForUpdate(JOB_ID)).thenReturn(Optional.of(failed));
    when(accountService.ensureUsable(any())).thenReturn(account());
    when(jobRepository.uploadOutcome(JOB_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service(RenderQualityGate.reportOnly()).retry(USER_ID, USER_ID, JOB_ID))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("PUBLISHING_OUTCOME_UNCERTAIN"));
    verify(jobRepository, never()).update(any());
  }

  @Test
  void reconcilesKnownPublishedPostWithoutRetrying() {
    when(jobRepository.findByIdForUpdate(JOB_ID)).thenReturn(Optional.of(failedJob()));
    PublishingJobService service = service(RenderQualityGate.reportOnly());

    PublishingJob resolved = service.reconcileUpload(USER_ID, USER_ID, JOB_ID, true, "post-123", "Checked channel");

    assertThat(resolved.status()).isEqualTo(PublishingStatus.PUBLISHED);
    assertThat(resolved.externalPostId()).isEqualTo("post-123");
    verify(jobRepository).update(resolved);
    verify(jobRepository, never()).updateUploadOutcome(any(), any());
  }

  @Test
  void reconciliationDoesNotReplaceAnExistingPostId() {
    PublishingJob failedWithPost = job().published("existing-post", NOW).failed("error", NOW);
    when(jobRepository.findByIdForUpdate(JOB_ID)).thenReturn(Optional.of(failedWithPost));

    assertThatThrownBy(() ->
            service(RenderQualityGate.reportOnly())
                .reconcileUpload(USER_ID, USER_ID, JOB_ID, true, "different-post", "Checked"))
        .isInstanceOf(ApplicationException.class);
    verify(jobRepository, never()).update(any());
  }

  @Test
  void recordingNotPublishedDoesNotStartAnotherUpload() {
    when(jobRepository.findByIdForUpdate(JOB_ID)).thenReturn(Optional.of(failedJob()));
    PublishingJobService service = service(RenderQualityGate.reportOnly());

    PublishingJob resolved = service.reconcileUpload(USER_ID, USER_ID, JOB_ID, false, null, "Checked channel");

    assertThat(resolved.status()).isEqualTo(PublishingStatus.FAILED);
    verify(jobRepository).updateUploadOutcome(JOB_ID, "NOT_PUBLISHED");
    verify(jobRepository, never()).update(any());
  }

  @Test
  void refusesReconciliationOfAnActiveUpload() {
    when(jobRepository.findByIdForUpdate(JOB_ID))
        .thenReturn(Optional.of(job().withStatus(PublishingStatus.PUBLISHING, NOW)));
    PublishingJobService service = service(RenderQualityGate.reportOnly());

    assertThatThrownBy(() -> service.reconcileUpload(USER_ID, USER_ID, JOB_ID, false, null, "Checked"))
        .isInstanceOf(ApplicationException.class);
    verify(jobRepository, never()).updateUploadOutcome(any(), any());
  }

  private PublishingJobService service(RenderQualityGate gate) {
    return service(gate, List.of());
  }

  private PublishingJobService service(RenderQualityGate gate, List<SocialPublishingProvider> providers) {
    TransactionRunner transactions =
        new TransactionRunner() {
          @Override
          public <T> T inTransaction(Supplier<T> work) {
            return work.get();
          }
        };
    return new PublishingJobService(
        jobRepository,
        attemptRepository,
        accountRepository,
        projectRepository,
        renderRepository,
        mock(EngagementRepository.class),
        accountService,
        mediaDeliveryService,
        gate,
        qualityOverrides,
        providers,
        auditPort,
        transactions,
        idGenerator,
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static PublishingJobService.CreatePublishingJobCommand createCommand() {
    return new PublishingJobService.CreatePublishingJobCommand(
        PROJECT_ID, ACCOUNT_ID, NOW, "Midnight tales", "Midnight tales", null, false, null);
  }

  @Test
  void refusesToCreateAPublishingJobForARenderWhoseReportBlocked() {
    PublishingJobService service = service(RenderQualityGate.blocking());

    assertThatThrownBy(() -> service.create(USER_ID, USER_ID, createCommand()))
        .isInstanceOf(ApplicationException.class)
        .hasMessageContaining("CAPTION_OVERLAP");
    verify(jobRepository, never()).insert(any());
  }

  @Test
  void onlyObservesTheBlockingReportInReportOnlyMode() {
    PublishingJobService service = service(RenderQualityGate.reportOnly());

    PublishingJob created = service.create(USER_ID, USER_ID, createCommand());

    assertThat(created.videoProjectId()).isEqualTo(PROJECT_ID);
    verify(jobRepository).insert(any());
  }

  @Test
  void anAuditedOverrideOfThisRenderAuthorizesTheUploadItWasRecordedFor() {
    PublishingJobService service = service(RenderQualityGate.blocking());
    when(accountService.ensureUsable(any())).thenReturn(account());
    when(qualityOverrides.findByRenderId(RENDER_ID))
        .thenReturn(
            Optional.of(
                new com.yippilo.studio.domain.video.QualityOverride(
                    UUID.randomUUID(),
                    USER_ID,
                    PROJECT_ID,
                    RENDER_ID,
                    RenderQualityCheck.CHECK_VERSION,
                    "CAPTION_OVERLAP",
                    "captions reviewed by the creator",
                    USER_ID,
                    NOW)));

    PublishingJob created = service.create(USER_ID, USER_ID, createCommand());

    assertThat(created.videoProjectId()).isEqualTo(PROJECT_ID);
    verify(jobRepository).insert(any());
    // The override is audited with the codes it overrode — a held video is never reported as
    // passed.
    verify(auditPort)
        .record(
            org.mockito.ArgumentMatchers.argThat(entry ->
                "PUBLISHING_QUALITY_GATE_OVERRIDDEN".equals(entry.action())
                    && entry.detail().toString().contains("CAPTION_OVERLAP")));
  }

  @Test
  void anOverrideRecordedForADifferentRenderDoesNotAuthorizeThisOne() {
    PublishingJobService service = service(RenderQualityGate.blocking());
    when(qualityOverrides.findByRenderId(RENDER_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.create(USER_ID, USER_ID, createCommand()))
        .isInstanceOf(ApplicationException.class)
        .hasMessageContaining("CAPTION_OVERLAP");
    verify(jobRepository, never()).insert(any());
  }

  @Test
  void blocksTheUploadWhenTheReportOnTheRenderFailsBeforeTheUpload() {
    PublishingJobService service = service(RenderQualityGate.blocking());
    when(accountService.ensureUsable(any())).thenReturn(account());

    PublishingJobService.PublishOutcome outcome = service.publishJob(JOB_ID);

    assertThat(outcome.published()).isFalse();
    assertThat(outcome.detail()).contains("CAPTION_OVERLAP");
    // Nothing was delivered to the platform: the gate stops the upload before media delivery.
    verify(mediaDeliveryService, never()).deliverReachable(any(), any(), any());
    verify(attemptRepository).complete(any(), any(), any(), any(), any());
  }
}
