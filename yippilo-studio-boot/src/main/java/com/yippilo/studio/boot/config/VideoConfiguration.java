package com.yippilo.studio.boot.config;

import com.yippilo.studio.adapters.rendering.FfmpegMediaRenderer;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.jobs.port.BackgroundJobRepository;
import com.yippilo.studio.application.media.SceneTextQaService;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.video.RenderQualityGate;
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
import org.springframework.beans.factory.annotation.Value;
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

  /**
   * Publication quality gate. BLOCK holds a render whose report is absent, stale, incomplete or
   * failed; REPORT_ONLY records findings without preventing publication.
   */
  @Bean
  public RenderQualityGate renderQualityGate(
      com.yippilo.studio.application.settings.QualityGateSettingsService settings,
      @Value("${yippilo.quality.gate-mode:BLOCK}") String mode) {
    RenderQualityGate.Mode parsed;
    try {
      parsed =
          RenderQualityGate.Mode.valueOf(
              mode == null ? "BLOCK" : mode.trim().toUpperCase(java.util.Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("Invalid yippilo.quality.gate-mode: " + mode, exception);
    }
    log.info("Publication quality gate mode: {}", parsed);
    return new RenderQualityGate(() ->
        settings.qualityGateEnabled()
            ? RenderQualityGate.Mode.BLOCK
            : RenderQualityGate.Mode.REPORT_ONLY);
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
      Clock clock,
      com.yippilo.studio.application.video.port.QualityOverrideRepository qualityOverrides,
      RenderQualityGate qualityGate) {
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
        clock,
        qualityOverrides,
        qualityGate);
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
      RenderingProperties properties,
      @org.springframework.beans.factory.annotation.Value(
              "${yippilo.quality.visual-check.enabled:false}")
          boolean visualCheckEnabled,
      org.springframework.beans.factory.ObjectProvider<SceneTextQaService> sceneTextQaProvider) {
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
        workDirRoot,
        // The OCR pass is opt-in: with the flag off no generated picture ever leaves the
        // deployment.
        visualCheckEnabled ? sceneTextQaProvider.getIfAvailable() : null);
  }

  /**
   * Reads the lettering an image model painted into a generated picture (P2.3, REQ-VQ-03) through
   * the routed {@code VISUAL_CHECK} task. Off unless {@code yippilo.quality.visual-check.enabled}
   * is set and a vision model is mapped for the user.
   */
  @Bean
  public SceneTextQaService sceneTextQaService(
      ProviderInvocationService providerInvocationService) {
    return new SceneTextQaService(providerInvocationService);
  }

  /** Reconciles unfinished render attempts whose jobs are already terminal at startup. */
  @Bean
  @Order(20)
  public ApplicationRunner renderReconciliationRunner(VideoRenderService videoRenderService) {
    return args -> {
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
