package com.yippilo.studio.boot.config;

import com.yippilo.studio.adapters.rendering.FfmpegMediaRenderer;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.jobs.port.BackgroundJobRepository;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.video.TextOverlayRenderer;
import com.yippilo.studio.application.video.VideoLibraryQueryService;
import com.yippilo.studio.application.video.VideoProjectService;
import com.yippilo.studio.application.video.VideoRenderExecutor;
import com.yippilo.studio.application.video.VideoRenderService;
import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.application.video.port.RenderJobPublisher;
import com.yippilo.studio.application.video.port.VideoLibraryRepository;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.application.video.port.VideoSceneRepository;
import com.yippilo.studio.worker.concurrency.ConcurrencyLimiter;
import java.nio.file.Path;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/** Wires video project, render queueing/execution and FFmpeg rendering to ports. */
@Configuration
public class VideoConfiguration {

  private static final Logger log = LoggerFactory.getLogger(VideoConfiguration.class);

  @Bean
  public TextOverlayRenderer textOverlayRenderer() {
    return new TextOverlayRenderer();
  }

  @Bean
  public MediaRenderer mediaRenderer(RenderingProperties properties) {
    return new FfmpegMediaRenderer(
        new FfmpegMediaRenderer.Settings(
            properties.getFfmpegPath(), properties.getFfprobePath(), properties.getTimeout()));
  }

  @Bean(name = "renderConcurrencyLimiter")
  public ConcurrencyLimiter renderConcurrencyLimiter(RenderingProperties properties) {
    return new ConcurrencyLimiter(properties.getMaxConcurrent());
  }

  @Bean
  public VideoProjectService videoProjectService(
      VideoProjectRepository projectRepository,
      VideoSceneRepository sceneRepository,
      VideoRenderRepository renderRepository,
      ScriptService scriptService,
      ContentSeriesRepository seriesRepository,
      MediaAssetRepository assetRepository,
      ObjectStoragePort objectStoragePort,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new VideoProjectService(
        projectRepository,
        sceneRepository,
        renderRepository,
        scriptService,
        seriesRepository,
        assetRepository,
        objectStoragePort,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  @Bean
  public VideoRenderService videoRenderService(
      VideoProjectRepository projectRepository,
      VideoSceneRepository sceneRepository,
      VideoRenderRepository renderRepository,
      BackgroundJobRepository backgroundJobRepository,
      MediaAssetRepository assetRepository,
      JobService jobService,
      RenderJobPublisher renderJobPublisher,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new VideoRenderService(
        projectRepository,
        sceneRepository,
        renderRepository,
        backgroundJobRepository,
        assetRepository,
        jobService,
        renderJobPublisher,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  @Bean
  public VideoRenderExecutor videoRenderExecutor(
      VideoProjectRepository projectRepository,
      VideoSceneRepository sceneRepository,
      VideoRenderRepository renderRepository,
      MediaAssetRepository assetRepository,
      ObjectStoragePort objectStoragePort,
      MediaRenderer mediaRenderer,
      TextOverlayRenderer textOverlayRenderer,
      JobService jobService,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock,
      RenderingProperties properties) {
    Path workDirRoot =
        properties.getWorkDir() == null || properties.getWorkDir().isBlank()
            ? Path.of(System.getProperty("java.io.tmpdir"), "yippilo-render")
            : Path.of(properties.getWorkDir().trim());
    return new VideoRenderExecutor(
        projectRepository,
        sceneRepository,
        renderRepository,
        assetRepository,
        objectStoragePort,
        mediaRenderer,
        textOverlayRenderer,
        jobService,
        auditPort,
        transactions,
        clock,
        workDirRoot);
  }

  /**
   * Recovers durable background jobs and reconciles unfinished render attempts at startup (T046):
   * stale RUNNING jobs become FAILED (JOB_ABANDONED) and their render attempts are marked FAILED
   * with the job error so the user can retry.
   */
  @Bean
  @Order(20)
  public ApplicationRunner renderReconciliationRunner(
      JobService jobService,
      VideoRenderService videoRenderService,
      MediaProperties mediaProperties,
      Clock clock) {
    return args -> {
      jobService.recoverStaleRunning(
          clock.instant().minus(mediaProperties.getStaleJobThreshold()), "JOB_ABANDONED");
      int reconciled = videoRenderService.reconcileUnfinishedRenders();
      if (reconciled > 0) {
        log.warn("Reconciled {} unfinished render attempts after abandoned jobs", reconciled);
      }
    };
  }

  @Bean
  public VideoLibraryQueryService videoLibraryQueryService(VideoLibraryRepository repository) {
    return new VideoLibraryQueryService(repository);
  }
}
