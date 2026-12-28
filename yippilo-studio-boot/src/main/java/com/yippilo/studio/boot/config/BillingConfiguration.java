package com.yippilo.studio.boot.config;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.dashboard.DashboardService;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.provider.UsageExportService;
import com.yippilo.studio.application.provider.UsageQueryService;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.settings.DevelopmentResetService;
import com.yippilo.studio.application.settings.SystemSettingsService;
import com.yippilo.studio.application.settings.port.DevelopmentResetPort;
import com.yippilo.studio.application.settings.port.SettingsRepository;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.AuditQueryPort;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.workspace.WorkspaceLifecycleService;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.application.workspace.port.WorkspaceExportPort;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Phase 9 wiring (T067-T072): usage export, dashboard queries, runtime settings, the
 * development-only reset and the workspace export/deletion lifecycle.
 */
@Configuration
public class BillingConfiguration {

  @Bean
  public UsageExportService usageExportService(UsageQueryService usageQueryService) {
    return new UsageExportService(usageQueryService);
  }

  @Bean
  public DashboardService dashboardService(
      WorkspaceService workspaceService,
      VideoProjectRepository projectRepository,
      PublishingJobRepository publishingJobRepository,
      ProviderRepository providerRepository,
      AutomationConfigRepository automationConfigRepository,
      UsageQueryService usageQueryService,
      AuditQueryPort auditQueryPort) {
    return new DashboardService(
        workspaceService,
        projectRepository,
        publishingJobRepository,
        providerRepository,
        automationConfigRepository,
        usageQueryService,
        auditQueryPort);
  }

  @Bean
  public SystemSettingsService systemSettingsService(
      SettingsRepository settingsRepository,
      WorkspaceService workspaceService,
      StorageProperties storageProperties,
      @Value("${yippilo.security.encryption-key-version:k1}") String encryptionKeyVersion,
      @Value("${yippilo.rendering.max-concurrent:2}") int renderWorkerConcurrency,
      @Value("${yippilo.api.public-mode:http}") String apiMode,
      @Value("${yippilo.billing.ai-billing-mode:HYBRID}") String defaultAiBillingMode) {
    return new SystemSettingsService(
        settingsRepository,
        workspaceService,
        encryptionKeyVersion,
        renderWorkerConcurrency,
        storageProperties.getBucket(),
        apiMode,
        defaultAiBillingMode);
  }

  @Bean
  public DevelopmentResetService developmentResetService(
      DevelopmentResetPort resetPort, WorkspaceService workspaceService, Environment environment) {
    boolean enabled = environment.acceptsProfiles(Profiles.of("dev", "local", "test"));
    return new DevelopmentResetService(resetPort, workspaceService, enabled);
  }

  @Bean
  public WorkspaceLifecycleService workspaceLifecycleService(
      WorkspaceService workspaceService,
      WorkspaceExportPort exportPort,
      ObjectStoragePort objectStoragePort,
      AuditPort auditPort,
      Clock clock) {
    return new WorkspaceLifecycleService(
        workspaceService, exportPort, objectStoragePort, auditPort, clock);
  }
}
