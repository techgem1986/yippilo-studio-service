package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.application.video.port.VideoSceneRepository;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.video.RenderQuality;
import com.yippilo.studio.domain.video.RenderStatus;
import com.yippilo.studio.domain.video.SubtitleStyle;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoResolution;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class VideoRenderExecutorTest {

  private static final Instant NOW = Instant.parse("2026-12-26T10:00:00Z");
  private static final UUID PROJECT_ID = new UUID(0, 1);
  private static final UUID WORKSPACE_ID = new UUID(0, 2);
  private static final UUID RENDER_ID = new UUID(0, 3);
  private static final UUID JOB_ID = new UUID(0, 4);

  @Test
  void failsQueuedAttemptIfManifestChangedBeforeWorkerStarts() {
    VideoProjectRepository projectRepository = mock(VideoProjectRepository.class);
    VideoSceneRepository sceneRepository = mock(VideoSceneRepository.class);
    VideoRenderRepository renderRepository = mock(VideoRenderRepository.class);
    MediaAssetRepository assetRepository = mock(MediaAssetRepository.class);
    ObjectStoragePort storage = mock(ObjectStoragePort.class);
    MediaRenderer mediaRenderer = mock(MediaRenderer.class);
    JobService jobService = mock(JobService.class);
    AuditPort auditPort = mock(AuditPort.class);
    VideoRender render =
        new VideoRender(
            RENDER_ID,
            PROJECT_ID,
            WORKSPACE_ID,
            1,
            RenderStatus.QUEUED,
            1,
            RenderQuality.STANDARD,
            AspectRatio.PORTRAIT,
            VideoResolution.P1080,
            30,
            VideoRender.RENDERER_FFMPEG,
            JOB_ID,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            NOW);
    VideoProject changedProject =
        new VideoProject(
            PROJECT_ID,
            WORKSPACE_ID,
            null,
            null,
            "Changed project",
            VideoProductionStatus.RENDER_QUEUED,
            AspectRatio.PORTRAIT,
            VideoResolution.P1080,
            30,
            2,
            null,
            null,
            SubtitleStyle.CAPTION_BLOCK,
            false,
            null,
            NOW,
            NOW);
    when(renderRepository.findById(RENDER_ID)).thenReturn(Optional.of(render));
    when(renderRepository.findByIdForUpdate(RENDER_ID)).thenReturn(Optional.of(render));
    when(projectRepository.findByIdForUpdate(PROJECT_ID)).thenReturn(Optional.of(changedProject));
    TransactionRunner transactions =
        new TransactionRunner() {
          @Override
          public <T> T inTransaction(Supplier<T> work) {
            return work.get();
          }
        };
    VideoRenderExecutor executor =
        new VideoRenderExecutor(
            projectRepository,
            sceneRepository,
            renderRepository,
            assetRepository,
            storage,
            mediaRenderer,
            new TextOverlayRenderer(),
            jobService,
            auditPort,
            transactions,
            Clock.fixed(NOW, ZoneOffset.UTC),
            Path.of("target", "render-test"));

    executor.execute(JOB_ID, RENDER_ID, PROJECT_ID, WORKSPACE_ID);

    ArgumentCaptor<VideoRender> failedAttempt = ArgumentCaptor.forClass(VideoRender.class);
    verify(renderRepository).update(failedAttempt.capture());
    assertThat(failedAttempt.getValue().status()).isEqualTo(RenderStatus.FAILED);
    assertThat(failedAttempt.getValue().failedReason()).startsWith("MANIFEST_REVISION_CHANGED:");
    verify(sceneRepository, never()).listByProject(PROJECT_ID);
    verify(assetRepository, never()).findById(any());
    verify(mediaRenderer, never()).render(any());
    verify(jobService).fail(eq(JOB_ID), anyString());
  }
}
