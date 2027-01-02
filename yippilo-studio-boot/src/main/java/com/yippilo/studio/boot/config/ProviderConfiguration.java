package com.yippilo.studio.boot.config;

import com.yippilo.studio.adapters.provider.CloudflareWorkersAiThrottle;
import com.yippilo.studio.application.billing.BillingLedgerService;
import com.yippilo.studio.application.billing.port.BillingAccountRepository;
import com.yippilo.studio.application.billing.port.CreditTransactionRepository;
import com.yippilo.studio.application.billing.port.ReconciliationRepository;
import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.provider.BudgetService;
import com.yippilo.studio.application.provider.CredentialScopeMigrationService;
import com.yippilo.studio.application.provider.EncryptionRotationService;
import com.yippilo.studio.application.provider.ModelRoutingService;
import com.yippilo.studio.application.provider.ProviderAdmissionService;
import com.yippilo.studio.application.provider.ProviderCatalogSeeder;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.provider.ProviderLimits;
import com.yippilo.studio.application.provider.UsageQueryService;
import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderAdapterRegistry;
import com.yippilo.studio.application.provider.port.BalanceSnapshotRepository;
import com.yippilo.studio.application.provider.port.BudgetRepository;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.EndpointGuard;
import com.yippilo.studio.application.provider.port.ManagedBillingGateway;
import com.yippilo.studio.application.provider.port.ModelRepository;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SpendReservationRepository;
import com.yippilo.studio.application.provider.port.TaskMappingRepository;
import com.yippilo.studio.application.provider.port.UsageRepository;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/** Wires the provider-hub use cases to adapter ports and seeds the static provider catalog. */
@Configuration
public class ProviderConfiguration {

  private static final Logger log = LoggerFactory.getLogger(ProviderConfiguration.class);

  @Bean
  public ProviderLimits providerLimits(ProviderProperties properties) {
    return new ProviderLimits(
        properties.getMaxInputTokens(),
        properties.getMaxOutputTokens(),
        properties.getRetryBackoff());
  }

  /** Pacing/capacity-retry policy consumed by the Cloudflare Workers AI adapter (FR-AI-014). */
  @Bean
  public CloudflareWorkersAiThrottle cloudflareWorkersAiThrottle(
      CloudflareThrottleProperties properties) {
    return new CloudflareWorkersAiThrottle(
        properties.getRequestsPerMinute(),
        properties.getImageRequestsPerMinute(),
        properties.getImageMinInterval(),
        properties.getCapacityRetries(),
        properties.getCapacityBackoff());
  }

  @Bean
  public ProviderAdapterRegistry providerAdapterRegistry(List<ProviderAdapter> adapters) {
    return new ProviderAdapterRegistry(adapters);
  }

  @Bean
  public BudgetService budgetService(
      BudgetRepository budgetRepository,
      CredentialRepository credentialRepository,
      SpendReservationRepository spendRepository,
      AdminGuard adminGuard,
      IdGenerator idGenerator,
      Clock clock,
      TransactionRunner transactions,
      AuditPort auditPort) {
    return new BudgetService(
        budgetRepository,
        credentialRepository,
        spendRepository,
        adminGuard,
        idGenerator,
        clock,
        transactions,
        auditPort);
  }

  @Bean
  public ProviderHubService providerHubService(
      ProviderRepository providerRepository,
      CredentialRepository credentialRepository,
      ModelRepository modelRepository,
      TaskMappingRepository taskMappingRepository,
      BalanceSnapshotRepository balanceSnapshotRepository,
      BudgetRepository budgetRepository,
      BudgetService budgetService,
      ProviderAdapterRegistry adapterRegistry,
      SecretCipher secretCipher,
      EndpointGuard endpointGuard,
      AdminGuard adminGuard,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new ProviderHubService(
        providerRepository,
        credentialRepository,
        modelRepository,
        taskMappingRepository,
        balanceSnapshotRepository,
        budgetRepository,
        budgetService,
        adapterRegistry,
        secretCipher,
        endpointGuard,
        adminGuard,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  @Bean
  public ModelRoutingService modelRoutingService(
      TaskMappingRepository taskMappingRepository,
      ModelRepository modelRepository,
      ProviderRepository providerRepository,
      CredentialRepository credentialRepository,
      ProviderAdapterRegistry providerAdapterRegistry,
      AdminGuard adminGuard,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock) {
    return new ModelRoutingService(
        taskMappingRepository,
        modelRepository,
        providerRepository,
        credentialRepository,
        providerAdapterRegistry,
        adminGuard,
        auditPort,
        transactions,
        clock);
  }

  @Bean
  public BillingLedgerService billingLedgerService(
      BillingAccountRepository billingAccountRepository,
      CreditTransactionRepository creditTransactionRepository,
      ReconciliationRepository reconciliationRepository,
      ManagedBillingGateway managedBillingGateway,
      IdGenerator idGenerator,
      Clock clock) {
    return new BillingLedgerService(
        billingAccountRepository,
        creditTransactionRepository,
        reconciliationRepository,
        managedBillingGateway,
        idGenerator,
        clock);
  }

  @Bean
  public ProviderAdmissionService providerAdmissionService(
      CredentialRepository credentialRepository,
      SpendReservationRepository spendRepository,
      UsageRepository usageRepository,
      BudgetRepository budgetRepository,
      ManagedBillingGateway managedBillingGateway,
      BillingLedgerService billingLedgerService,
      ProviderLimits providerLimits,
      IdGenerator idGenerator,
      Clock clock,
      TransactionRunner transactions,
      AuditPort auditPort,
      AdminGuard adminGuard) {
    return new ProviderAdmissionService(
        credentialRepository,
        spendRepository,
        usageRepository,
        budgetRepository,
        managedBillingGateway,
        billingLedgerService,
        providerLimits,
        idGenerator,
        clock,
        transactions,
        auditPort,
        adminGuard);
  }

  @Bean
  public ProviderInvocationService providerInvocationService(
      ModelRoutingService routingService,
      CredentialRepository credentialRepository,
      SecretCipher secretCipher,
      EndpointGuard endpointGuard,
      ProviderAdapterRegistry adapterRegistry,
      ProviderAdmissionService admissionService,
      ManagedBillingGateway managedBillingGateway,
      ProviderLimits providerLimits,
      IdGenerator idGenerator,
      Clock clock) {
    return new ProviderInvocationService(
        routingService,
        credentialRepository,
        secretCipher,
        endpointGuard,
        adapterRegistry,
        admissionService,
        managedBillingGateway,
        providerLimits,
        idGenerator,
        clock);
  }

  @Bean
  public UsageQueryService usageQueryService(
      UsageRepository usageRepository, AdminGuard adminGuard, Clock clock) {
    return new UsageQueryService(usageRepository, adminGuard, clock);
  }

  @Bean
  public EncryptionRotationService encryptionRotationService(
      AdminGuard adminGuard,
      CredentialRepository credentialRepository,
      SecretCipher secretCipher,
      TransactionRunner transactions,
      AuditPort auditPort,
      Clock clock) {
    return new EncryptionRotationService(
        adminGuard, credentialRepository, secretCipher, transactions, auditPort, clock);
  }

  @Bean
  public CredentialScopeMigrationService credentialScopeMigrationService(
      CredentialRepository credentialRepository, SecretCipher secretCipher, Clock clock) {
    return new CredentialScopeMigrationService(credentialRepository, secretCipher, clock);
  }

  /** Re-encrypts legacy workspace-bound credentials to the platform AAD once at startup (V020). */
  @Bean
  @Order(3)
  public ApplicationRunner credentialScopeMigrationRunner(
      CredentialScopeMigrationService migrationService) {
    return args -> {
      try {
        CredentialScopeMigrationService.MigrationResult result =
            migrationService.migrateLegacyScopes();
        if (result.migrated() > 0 || result.failed() > 0) {
          log.info(
              "Re-encrypted {} legacy-scoped provider credentials ({} skipped, {} failed)",
              result.migrated(),
              result.skipped(),
              result.failed());
        }
      } catch (RuntimeException exception) {
        log.warn("Legacy credential scope migration skipped: {}", exception.getMessage());
      }
    };
  }

  @Bean
  public ProviderCatalogSeeder providerCatalogSeeder(
      ProviderRepository providerRepository,
      ProviderAdapterRegistry adapterRegistry,
      IdGenerator idGenerator,
      Clock clock) {
    return new ProviderCatalogSeeder(providerRepository, adapterRegistry, idGenerator, clock);
  }

  @Bean
  @Order(2)
  public ApplicationRunner providerCatalogBootstrapRunner(
      ProviderCatalogSeeder catalogSeeder, ProviderProperties properties) {
    return args -> {
      if (!properties.isSeedCatalog()) {
        return;
      }
      int inserted = catalogSeeder.seedCatalog();
      if (inserted > 0) {
        log.info("Seeded {} built-in provider catalog entries", inserted);
      }
    };
  }
}
