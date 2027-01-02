package com.yippilo.studio.boot.config;

import com.yippilo.studio.application.analytics.AdminUsageService;
import com.yippilo.studio.application.analytics.ExchangeRateService;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository;
import com.yippilo.studio.application.analytics.port.ExchangeRateSource;
import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.dashboard.DashboardService;
import com.yippilo.studio.application.provider.ProviderBillingService;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.UsageExportService;
import com.yippilo.studio.application.provider.billing.GoogleCloudBillingSettingsService;
import com.yippilo.studio.application.provider.billing.ProviderBillingAdapter;
import com.yippilo.studio.application.provider.billing.port.GoogleCloudBillingRepository;
import com.yippilo.studio.application.provider.billing.port.ServiceAccountInspector;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.shared.port.AuditPort;
import java.util.List;
import com.yippilo.studio.application.provider.UsageQueryService;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.settings.QualityGateSettingsService;
import com.yippilo.studio.application.settings.port.SettingsRepository;
import com.yippilo.studio.application.shared.port.AuditQueryPort;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Phase 9 wiring (T067-T072): usage export, dashboard queries, the quality gate and the user
 * export/deletion lifecycle.
 */
@Configuration
public class BillingConfiguration {

  @Bean
  public UsageExportService usageExportService(UsageQueryService usageQueryService) {
    return new UsageExportService(usageQueryService);
  }

  @Bean
  public DashboardService dashboardService(
      VideoProjectRepository projectRepository,
      PublishingJobRepository publishingJobRepository,
      ProviderRepository providerRepository,
      AutomationConfigRepository automationConfigRepository,
      UsageQueryService usageQueryService,
      AuditQueryPort auditQueryPort) {
    return new DashboardService(
        projectRepository,
        publishingJobRepository,
        providerRepository,
        automationConfigRepository,
        usageQueryService,
        auditQueryPort);
  }

  @Bean
  public QualityGateSettingsService qualityGateSettingsService(
      SettingsRepository settingsRepository,
      AdminGuard adminGuard,
      @Value("${yippilo.quality.gate-mode:BLOCK}") String defaultQualityGateMode) {
    return new QualityGateSettingsService(
        settingsRepository,
        adminGuard,
        !"REPORT_ONLY".equalsIgnoreCase(defaultQualityGateMode));
  }

  @Bean
  public GoogleCloudBillingSettingsService googleCloudBillingSettingsService(
      GoogleCloudBillingRepository repository,
      ServiceAccountInspector inspector,
      SecretCipher secretCipher,
      AdminGuard adminGuard,
      AuditPort auditPort,
      Clock clock) {
    return new GoogleCloudBillingSettingsService(
        repository, inspector, secretCipher, adminGuard, auditPort, clock);
  }

  @Bean
  public ProviderBillingService providerBillingService(
      ProviderHubService providerHubService,
      GoogleCloudBillingSettingsService googleCloudBillingSettingsService,
      List<ProviderBillingAdapter> adapters,
      AdminGuard adminGuard,
      Clock clock) {
    return new ProviderBillingService(
        providerHubService, googleCloudBillingSettingsService, adapters, adminGuard, clock);
  }

  @Bean
  public ExchangeRateService exchangeRateService(ExchangeRateSource source, Clock clock) {
    return new ExchangeRateService(source, clock);
  }

  @Bean
  public AdminUsageService adminUsageService(
      AdminUsageRepository adminUsageRepository, AdminGuard adminGuard, Clock clock) {
    return new AdminUsageService(adminUsageRepository, adminGuard, clock);
  }
}
