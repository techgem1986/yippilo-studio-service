package com.yippilo.studio.boot.config;

import com.yippilo.studio.adapters.provider.CloudflareWorkersAiThrottle;
import com.yippilo.studio.application.billing.BillingLedgerService;
import com.yippilo.studio.application.billing.port.BillingAccountRepository;
import com.yippilo.studio.application.billing.port.CreditTransactionRepository;
import com.yippilo.studio.application.billing.port.ReconciliationRepository;
import com.yippilo.studio.application.provider.BudgetService;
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
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.application.workspace.port.WorkspaceProvisioner;
import com.yippilo.studio.application.workspace.port.WorkspaceRepository;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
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
      WorkspaceService workspaceService,
      IdGenerator idGenerator,
      Clock clock,
      TransactionRunner transactions,
      AuditPort auditPort) {
    return new BudgetService(
        budgetRepository,
        credentialRepository,
        spendRepository,
        workspaceService,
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
      WorkspaceService workspaceService,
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
        workspaceService,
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
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock) {
    return new ModelRoutingService(
        taskMappingRepository,
        modelRepository,
        providerRepository,
        credentialRepository,
        providerAdapterRegistry,
        workspaceService,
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
      WorkspaceService workspaceService,
      IdGenerator idGenerator,
      Clock clock) {
    return new BillingLedgerService(
        billingAccountRepository,
        creditTransactionRepository,
        reconciliationRepository,
        managedBillingGateway,
        workspaceService,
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
      TransactionRunner transactions) {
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
        transactions);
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
      UsageRepository usageRepository, WorkspaceService workspaceService, Clock clock) {
    return new UsageQueryService(usageRepository, workspaceService, clock);
  }

  @Bean
  public EncryptionRotationService encryptionRotationService(
      WorkspaceService workspaceService,
      CredentialRepository credentialRepository,
      SecretCipher secretCipher,
      TransactionRunner transactions,
      AuditPort auditPort,
      Clock clock) {
    return new EncryptionRotationService(
        workspaceService, credentialRepository, secretCipher, transactions, auditPort, clock);
  }

  @Bean
  public ProviderCatalogSeeder providerCatalogSeeder(
      ProviderRepository providerRepository,
      ProviderAdapterRegistry adapterRegistry,
      IdGenerator idGenerator,
      Clock clock) {
    return new ProviderCatalogSeeder(providerRepository, adapterRegistry, idGenerator, clock);
  }

  /** New workspaces get their own copy of the built-in provider catalog (FR-WS-004). */
  @Bean
  public WorkspaceProvisioner providerCatalogProvisioner(ProviderCatalogSeeder catalogSeeder) {
    return catalogSeeder::seedForWorkspace;
  }

  @Bean
  @Order(2)
  public ApplicationRunner providerCatalogBootstrapRunner(
      ProviderCatalogSeeder catalogSeeder,
      WorkspaceRepository workspaceRepository,
      ProviderProperties properties) {
    return args -> {
      if (!properties.isSeedCatalog()) {
        return;
      }
      int inserted = 0;
      for (UUID workspaceId : workspaceRepository.findAllIds()) {
        inserted += catalogSeeder.seedForWorkspace(workspaceId);
      }
      if (inserted > 0) {
        log.info("Seeded {} built-in provider catalog entries across workspaces", inserted);
      }
    };
  }
}
