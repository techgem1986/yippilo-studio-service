package com.yippilo.studio.boot.config;

import com.yippilo.studio.adapters.storage.S3ObjectStorageAdapter;
import com.yippilo.studio.adapters.storage.S3StorageSettings;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.content.port.ScriptRepository;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.jobs.port.GenerationJobPublisher;
import com.yippilo.studio.application.media.MediaAssetService;
import com.yippilo.studio.application.media.MediaContentPolicy;
import com.yippilo.studio.application.media.MediaGenerationService;
import com.yippilo.studio.application.media.port.MalwareScanPort;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the media library and media generation use cases to ports and infrastructure. */
@Configuration
public class MediaConfiguration {

  private static final Logger log = LoggerFactory.getLogger(MediaConfiguration.class);

  @Bean
  public MediaContentPolicy mediaContentPolicy(MediaProperties properties) {
    return new MediaContentPolicy(properties.getMaxUploadBytes());
  }

  @Bean
  public ObjectStoragePort objectStoragePort(StorageProperties properties) {
    return new S3ObjectStorageAdapter(
        new S3StorageSettings(
            properties.getEndpoint(),
            properties.getPublicEndpoint(),
            properties.getRegion(),
            properties.getAccessKey(),
            properties.getSecretKey(),
            properties.getBucket(),
            properties.isPathStyleAccess()));
  }

  @Bean
  public MediaAssetService mediaAssetService(
      MediaAssetRepository assetRepository,
      ObjectStoragePort objectStoragePort,
      MalwareScanPort malwareScanPort,
      MediaContentPolicy mediaContentPolicy,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock,
      MediaProperties mediaProperties) {
    return new MediaAssetService(
        assetRepository,
        objectStoragePort,
        malwareScanPort,
        mediaContentPolicy,
        workspaceService,
        auditPort,
        transactions,
        idGenerator,
        clock,
        mediaProperties.getSignedUrlTtl());
  }

  @Bean
  public MediaGenerationService mediaGenerationService(
      MediaAssetRepository assetRepository,
      ObjectStoragePort objectStoragePort,
      ProviderInvocationService providerInvocationService,
      JobService jobService,
      GenerationJobPublisher generationJobPublisher,
      WorkspaceService workspaceService,
      ScriptRepository scriptRepository,
      ContentSeriesRepository contentSeriesRepository,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new MediaGenerationService(
        assetRepository,
        objectStoragePort,
        providerInvocationService,
        jobService,
        generationJobPublisher,
        workspaceService,
        scriptRepository,
        contentSeriesRepository,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  /**
   * Recovers durable jobs left RUNNING by a crashed process so they can be retried instead of
   * blocking their idempotency key forever (FR-AUTO-011, T038).
   */
  @Bean
  public ApplicationRunner staleJobRecoveryRunner(
      JobService jobService, MediaProperties properties, Clock clock) {
    return args -> {
      int recovered =
          jobService.recoverStaleRunning(
              clock.instant().minus(properties.getStaleJobThreshold()), "JOB_ABANDONED");
      if (recovered > 0) {
        log.warn("Recovered {} stale RUNNING jobs as FAILED (JOB_ABANDONED)", recovered);
      }
    };
  }
}
