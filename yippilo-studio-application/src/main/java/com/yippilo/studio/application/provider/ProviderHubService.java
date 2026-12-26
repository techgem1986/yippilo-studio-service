package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.CredentialValidationResult;
import com.yippilo.studio.application.provider.ai.HealthCheckResult;
import com.yippilo.studio.application.provider.ai.ModelDiscovery;
import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderAdapterRegistry;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.port.BalanceSnapshotRepository;
import com.yippilo.studio.application.provider.port.BudgetRepository;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.EndpointGuard;
import com.yippilo.studio.application.provider.port.ModelRepository;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SecretCipherUnavailableException;
import com.yippilo.studio.application.provider.port.TaskMappingRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import com.yippilo.studio.application.shared.SecretMasker;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.provider.AuthType;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.DiscoverySource;
import com.yippilo.studio.domain.provider.HealthStatus;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.provider.ProviderBalanceSnapshot;
import com.yippilo.studio.domain.provider.ProviderCredential;
import com.yippilo.studio.domain.provider.ProviderModel;
import com.yippilo.studio.domain.provider.ValidationStatus;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Provider catalog, workspace credential and model discovery use cases (FR-AI-001..006, FR-AI-014,
 * FR-AI-015, FR-BILL-001/002). Provider catalog mutations and credential changes require workspace
 * ADMIN; reads, validation and health probes require an active member. Secrets are encrypted with
 * AAD bound to workspace+provider and only the masked view ever leaves this service.
 */
public final class ProviderHubService {

  /** Command to register a provider entry (or a custom OpenAI-compatible endpoint). */
  public record RegisterProviderCommand(
      String providerCode,
      String providerName,
      String vendor,
      String baseUrl,
      String authType,
      List<String> capabilities) {}

  /** Command to add a workspace credential. */
  public record AddCredentialCommand(
      UUID providerId,
      String credentialName,
      BillingMode billingMode,
      String apiKey,
      BigDecimal monthlyBudgetUsd) {}

  /** Result of a model discovery run. */
  public record ModelDiscoveryResult(
      UUID providerId, DiscoverySource source, int discovered, List<ProviderModel> models) {}

  /** Persisted provider health snapshot. */
  public record ProviderHealth(
      UUID providerId, HealthStatus health, Integer latencyMs, Instant checkedAt, String detail) {}

  private final ProviderRepository providerRepository;
  private final CredentialRepository credentialRepository;
  private final ModelRepository modelRepository;
  private final TaskMappingRepository taskMappingRepository;
  private final BalanceSnapshotRepository balanceSnapshotRepository;
  private final BudgetRepository budgetRepository;
  private final BudgetService budgetService;
  private final ProviderAdapterRegistry adapterRegistry;
  private final SecretCipher secretCipher;
  private final EndpointGuard endpointGuard;
  private final WorkspaceService workspaceService;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public ProviderHubService(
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
    this.providerRepository = providerRepository;
    this.credentialRepository = credentialRepository;
    this.modelRepository = modelRepository;
    this.taskMappingRepository = taskMappingRepository;
    this.balanceSnapshotRepository = balanceSnapshotRepository;
    this.budgetRepository = budgetRepository;
    this.budgetService = budgetService;
    this.adapterRegistry = adapterRegistry;
    this.secretCipher = secretCipher;
    this.endpointGuard = endpointGuard;
    this.workspaceService = workspaceService;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  /**
   * Seeds the built-in provider catalog from registered adapters (idempotent). Static, public
   * endpoints only; custom OpenAI-compatible endpoints are registered by a workspace admin.
   */
  public int seedCatalog() {
    int inserted = 0;
    Instant now = clock.instant();
    for (ProviderAdapter adapter : adapterRegistry.all()) {
      if (adapter.customEndpoint() || providerRepository.existsByCode(adapter.providerCode())) {
        continue;
      }
      List<Capability> capabilities =
          adapter.supportedCapabilities().stream()
              .sorted(Comparator.comparing(Enum::name))
              .toList();
      if (capabilities.isEmpty()) {
        continue;
      }
      try {
        Provider provider =
            new Provider(
                idGenerator.nextId(),
                adapter.providerCode(),
                adapter.displayName(),
                adapter.vendor(),
                adapter.defaultBaseUrl(),
                AuthType.API_KEY,
                true,
                false,
                capabilities,
                HealthStatus.UNKNOWN,
                null,
                null,
                null,
                now);
        providerRepository.insert(provider);
        inserted++;
      } catch (IllegalArgumentException exception) {
        throw new IllegalStateException(
            "Invalid static provider catalog entry for " + adapter.providerCode(), exception);
      }
    }
    return inserted;
  }

  public List<Provider> listProviders(UUID workspaceId) {
    return providerRepository.findAllForWorkspace(workspaceId);
  }

  public Provider getProvider(UUID providerId) {
    return providerRepository
        .findById(providerId)
        .orElseThrow(
            () -> ApplicationException.notFound("PROVIDER_NOT_FOUND", "Provider not found."));
  }

  public Provider registerProvider(
      UUID actorUserId, UUID workspaceId, RegisterProviderCommand command) {
    WorkspaceAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    String code = command.providerCode() == null ? "" : command.providerCode().trim();
    ProviderAdapter adapter =
        adapterRegistry
            .find(code)
            .orElseThrow(() ->
                ApplicationException.validation(
                    "UNSUPPORTED_PROVIDER_CODE",
                    "No adapter is registered for provider code '"
                        + code
                        + "'. Use a built-in code or openai_compatible for custom endpoints."));
    List<Capability> requested = parseCapabilities(command.capabilities());
    Set<Capability> supported = adapter.supportedCapabilities();
    List<Capability> capabilities;
    if (requested.isEmpty()) {
      capabilities = supported.stream().sorted(Comparator.comparing(Enum::name)).toList();
    } else {
      List<Capability> unsupported =
          requested.stream().filter(capability -> !supported.contains(capability)).toList();
      if (!unsupported.isEmpty()) {
        throw ApplicationException.validation(
            "UNSUPPORTED_CAPABILITY", "Provider " + code + " does not support: " + unsupported);
      }
      capabilities =
          requested.stream().distinct().sorted(Comparator.comparing(Enum::name)).toList();
    }
    String baseUrl = command.baseUrl() == null ? "" : command.baseUrl().trim();
    Provider provider;
    try {
      provider =
          new Provider(
              idGenerator.nextId(),
              code,
              command.providerName(),
              command.vendor(),
              baseUrl,
              parseAuthType(command.authType()),
              true,
              adapter.customEndpoint(),
              capabilities,
              HealthStatus.UNKNOWN,
              null,
              null,
              null,
              clock.instant());
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_PROVIDER", exception.getMessage());
    }
    endpointGuard.validateRegistration(toUri(provider.baseUrl()));
    Optional<Provider> existing = providerRepository.findByCode(code);
    if (existing.isPresent()) {
      Provider current = existing.get();
      if (!current.customEndpoint()
          && !adapter.customEndpoint()
          && providerRepository.existsRemoval(workspaceId, code)) {
        transactions.inTransaction(() -> {
          providerRepository.clearRemoval(workspaceId, code);
          providerRepository.update(
              current
                  .withProviderName(command.providerName())
                  .withBaseUrl(baseUrl, clock.instant()));
          auditPort.record(
              new AuditEntry(
                  workspaceId,
                  actorUserId,
                  "PROVIDER_RESTORED",
                  "provider",
                  current.id().toString(),
                  Map.of("providerCode", code)));
        });
        return providerRepository.findById(current.id()).orElse(current);
      }
      throw ApplicationException.conflict(
          "PROVIDER_CODE_EXISTS", "A provider with code '" + code + "' already exists.");
    }
    transactions.inTransaction(() -> {
      providerRepository.insert(provider);
      providerRepository.clearRemoval(workspaceId, provider.providerCode());
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "PROVIDER_REGISTERED",
              "provider",
              provider.id().toString(),
              Map.of(
                  "providerCode", provider.providerCode(),
                  "customEndpoint", provider.customEndpoint())));
    });
    return provider;
  }

  public Provider updateProvider(
      UUID actorUserId, UUID workspaceId, UUID providerId, String baseUrl, Boolean enabled) {
    WorkspaceAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    Provider existing = getProvider(providerId);
    Provider updated = existing;
    if (baseUrl != null && !baseUrl.isBlank() && !baseUrl.trim().equals(existing.baseUrl())) {
      try {
        updated = updated.withBaseUrl(baseUrl.trim(), clock.instant());
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation("INVALID_PROVIDER", exception.getMessage());
      }
      endpointGuard.validateRegistration(toUri(updated.baseUrl()));
    }
    if (enabled != null) {
      updated = updated.withEnabled(enabled);
    }
    Provider toPersist = updated;
    if (!toPersist.equals(existing)) {
      transactions.inTransaction(() -> {
        providerRepository.update(toPersist);
        auditPort.record(
            new AuditEntry(
                workspaceId,
                actorUserId,
                "PROVIDER_UPDATED",
                "provider",
                providerId.toString(),
                Map.of(
                    "enabled", toPersist.enabled(),
                    "baseUrlChanged", !toPersist.baseUrl().equals(existing.baseUrl()))));
      });
    }
    return toPersist;
  }

  /**
   * Deregisters/deletes a provider (FR-AI-001). The caller must be a workspace ADMIN. Deletion is
   * refused while other workspaces still hold credentials or task routes that reference its models,
   * because the provider catalog and its models are shared. Removing the active workspace's
   * credentials and its task routes (FK SET NULL) is expected and confirmed by the caller. Built-in
   * provider codes are tombstoned so startup seeding does not recreate them until re-registered.
   */
  public void deleteProvider(UUID actorUserId, UUID workspaceId, UUID providerId) {
    WorkspaceAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    Provider provider = getProvider(providerId);
    if (credentialRepository.existsForProviderOutsideWorkspace(providerId, workspaceId)) {
      throw ApplicationException.conflict(
          "PROVIDER_IN_USE",
          "This provider still has credentials in another workspace; remove them before deleting it.");
    }
    if (taskMappingRepository.existsOutsideWorkspaceForProvider(providerId, workspaceId)) {
      throw ApplicationException.conflict(
          "PROVIDER_IN_USE",
          "This provider's models are routed in another workspace; update those routes before deleting it.");
    }
    boolean builtInCatalogEntry =
        adapterRegistry
            .find(provider.providerCode())
            .map(adapter -> !adapter.customEndpoint())
            .orElse(false);
    transactions.inTransaction(() -> {
      if (builtInCatalogEntry) {
        credentialRepository.deleteByWorkspaceAndProvider(workspaceId, providerId);
        taskMappingRepository.clearForWorkspaceAndProvider(workspaceId, providerId);
        providerRepository.recordRemoval(workspaceId, provider.providerCode(), clock.instant());
      } else {
        providerRepository.deleteById(providerId);
      }
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "PROVIDER_DELETED",
              "provider",
              providerId.toString(),
              Map.of(
                  "providerCode", provider.providerCode(),
                  "customEndpoint", provider.customEndpoint())));
    });
  }

  public ModelDiscoveryResult discoverModels(UUID actorUserId, UUID workspaceId, UUID providerId) {
    WorkspaceAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    Provider provider = getProvider(providerId);
    ProviderAdapter adapter = requireAdapter(provider);
    ProviderCredential credential = requireEnabledCredential(workspaceId, providerId);
    CredentialContext context = credentialContext(provider, credential);
    endpointGuard.validateForCall(toUri(provider.baseUrl()));
    ModelDiscovery discovery;
    try {
      discovery = adapter.discoverModels(context);
    } catch (ProviderCallException exception) {
      throw ProviderErrors.toApplicationException(exception);
    }
    Instant now = clock.instant();
    List<ProviderModel> candidates = new ArrayList<>();
    for (var discovered : discovery.models()) {
      try {
        candidates.add(
            new ProviderModel(
                idGenerator.nextId(),
                providerId,
                discovered.externalModelId(),
                discovered.displayName(),
                discovered.modelType(),
                discovered.capabilities(),
                discovered.capabilitiesSource(),
                discovered.pricing(),
                true,
                discovered.latencyMs(),
                now));
      } catch (IllegalArgumentException exception) {
        // A malformed entry from a provider response must never abort discovery for the others.
      }
    }
    transactions.inTransaction(() -> {
      modelRepository.upsertDiscovered(providerId, candidates);
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "MODELS_DISCOVERED",
              "provider",
              providerId.toString(),
              Map.of(
                  "source", discovery.source().name(),
                  "discovered", discovery.models().size())));
    });
    return new ModelDiscoveryResult(
        providerId,
        discovery.source(),
        discovery.models().size(),
        modelRepository.listByProvider(providerId));
  }

  public ProviderHealth checkHealth(UUID actorUserId, UUID workspaceId, UUID providerId) {
    WorkspaceAccess.requireMember(workspaceService, workspaceId, actorUserId);
    Provider provider = getProvider(providerId);
    Instant now = clock.instant();
    Optional<ProviderAdapter> adapter = adapterRegistry.find(provider.providerCode());
    if (adapter.isEmpty()) {
      Provider updated =
          provider.withHealth(
              HealthStatus.DOWN,
              null,
              now,
              "No adapter is registered for provider code " + provider.providerCode() + ".");
      providerRepository.update(updated);
      return new ProviderHealth(providerId, HealthStatus.DOWN, null, now, updated.healthDetail());
    }
    List<ProviderCredential> credentials =
        credentialRepository.listByWorkspaceAndProvider(workspaceId, providerId);
    Optional<ProviderCredential> credential = pickCredential(credentials);
    if (credential.isEmpty()) {
      String detail = "No enabled credential is configured for this workspace.";
      providerRepository.update(provider.withHealth(HealthStatus.DOWN, null, now, detail));
      return new ProviderHealth(providerId, HealthStatus.DOWN, null, now, detail);
    }
    HealthCheckResult result;
    try {
      CredentialContext context = credentialContext(provider, credential.get());
      endpointGuard.validateForCall(toUri(provider.baseUrl()));
      result = adapter.get().health(context);
      adapter
          .get()
          .fetchBalance(context)
          .ifPresent(
              balance -> persistBalance(workspaceId, providerId, credential.get().id(), balance));
    } catch (ProviderCallException exception) {
      result =
          HealthCheckResult.of(
              HealthStatus.DOWN, null, safeMessage(exception, "Provider health probe failed."));
    } catch (ApplicationException exception) {
      result =
          HealthCheckResult.of(
              HealthStatus.DOWN, null, safeMessage(exception, "Provider health probe failed."));
    }
    String detail = balanceAwareDetail(result);
    providerRepository.update(
        provider.withHealth(result.status(), result.latencyMs(), now, detail));
    return new ProviderHealth(providerId, result.status(), result.latencyMs(), now, detail);
  }

  private String balanceAwareDetail(HealthCheckResult result) {
    String detail = result.detail() == null ? "" : result.detail();
    if (result.balance() != null && result.balance().balance() != null) {
      String unit = result.balance().unit() == null ? "" : " " + result.balance().unit();
      String balance = "; provider balance " + result.balance().balance().toPlainString() + unit;
      return (detail + balance).trim();
    }
    return detail;
  }

  private void persistBalance(
      UUID workspaceId,
      UUID providerId,
      UUID credentialId,
      HealthCheckResult.ProviderBalance balance) {
    ProviderBalanceSnapshot snapshot =
        new ProviderBalanceSnapshot(
            idGenerator.nextId(),
            workspaceId,
            providerId,
            credentialId,
            balance.balance(),
            balance.unit(),
            balance.currency(),
            balance.detail());
    balanceSnapshotRepository.insert(snapshot);
  }

  public List<CredentialView> listCredentials(UUID actorUserId, UUID workspaceId) {
    WorkspaceAccess.requireMember(workspaceService, workspaceId, actorUserId);
    return credentialRepository.listByWorkspace(workspaceId).stream().map(this::toView).toList();
  }

  public CredentialView addCredential(
      UUID actorUserId, UUID workspaceId, AddCredentialCommand command) {
    WorkspaceAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    Provider provider =
        providerRepository
            .findById(command.providerId())
            .orElseThrow(
                () -> ApplicationException.notFound("PROVIDER_NOT_FOUND", "Provider not found."));
    String name = command.credentialName() == null ? "" : command.credentialName().trim();
    if (name.isEmpty() || name.length() > 120) {
      throw ApplicationException.validation(
          "INVALID_CREDENTIAL_NAME", "Credential name must be 1..120 characters.");
    }
    if (command.billingMode() == null) {
      throw ApplicationException.validation(
          "INVALID_BILLING_MODE", "Billing mode must be BYOK or MANAGED.");
    }
    String apiKey = validateApiKey(command.apiKey());
    if (command.monthlyBudgetUsd() != null && command.monthlyBudgetUsd().signum() < 0) {
      throw ApplicationException.validation("INVALID_BUDGET", "Monthly budget must be >= 0.");
    }
    boolean duplicate =
        credentialRepository.listByWorkspaceAndProvider(workspaceId, provider.id()).stream()
            .anyMatch(credential -> credential.credentialName().equalsIgnoreCase(name));
    if (duplicate) {
      throw ApplicationException.conflict(
          "CREDENTIAL_NAME_EXISTS",
          "A credential with that name already exists for this provider in the workspace.");
    }
    SecretCipher.EncryptedSecret encrypted;
    try {
      encrypted = secretCipher.encrypt(apiKey, associatedData(workspaceId, provider.id()));
    } catch (SecretCipherUnavailableException exception) {
      throw exception;
    }
    Instant now = clock.instant();
    ProviderCredential credential =
        new ProviderCredential(
            idGenerator.nextId(),
            workspaceId,
            provider.id(),
            name,
            command.billingMode(),
            encrypted.ciphertext(),
            SecretMasker.mask(apiKey),
            encrypted.keyVersion(),
            ValidationStatus.UNVALIDATED,
            null,
            true,
            actorUserId,
            now,
            now);
    transactions.inTransaction(() -> {
      credentialRepository.insert(credential);
      if (command.monthlyBudgetUsd() != null) {
        budgetService.upsertCredentialMonthlyBudget(
            workspaceId, credential.id(), command.monthlyBudgetUsd(), "USD", actorUserId);
      }
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "CREDENTIAL_ADDED",
              "provider_credential",
              credential.id().toString(),
              Map.of(
                  "providerId", provider.id().toString(),
                  "credentialName", credential.credentialName(),
                  "billingMode", credential.billingMode().name(),
                  "encryptionKeyVersion", credential.encryptionKeyVersion())));
    });
    return toView(credential);
  }

  public CredentialView validateCredential(UUID actorUserId, UUID workspaceId, UUID credentialId) {
    WorkspaceAccess.requireMember(workspaceService, workspaceId, actorUserId);
    ProviderCredential credential = requireCredential(workspaceId, credentialId);
    Provider provider = getProvider(credential.providerId());
    ProviderAdapter adapter = requireAdapter(provider);
    CredentialContext context = credentialContext(provider, credential);
    endpointGuard.validateForCall(toUri(provider.baseUrl()));
    CredentialValidationResult result;
    try {
      result = adapter.validate(context);
    } catch (ProviderCallException exception) {
      throw ProviderErrors.toApplicationException(exception);
    }
    Instant now = clock.instant();
    ValidationStatus status =
        result.status() == null ? ValidationStatus.UNVALIDATED : result.status();
    ProviderCredential updated = credential.withValidation(status, now, now);
    transactions.inTransaction(() -> {
      credentialRepository.updateValidation(credentialId, status, now, now);
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "CREDENTIAL_VALIDATED",
              "provider_credential",
              credentialId.toString(),
              Map.of("validationStatus", status.name())));
    });
    return toView(updated, result.detail());
  }

  public void deleteCredential(UUID actorUserId, UUID workspaceId, UUID credentialId) {
    WorkspaceAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    ProviderCredential credential = requireCredential(workspaceId, credentialId);
    transactions.inTransaction(() -> {
      budgetRepository.deleteCredentialBudgets(workspaceId, credentialId);
      credentialRepository.deleteById(credentialId);
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "CREDENTIAL_DELETED",
              "provider_credential",
              credentialId.toString(),
              Map.of(
                  "providerId", credential.providerId().toString(),
                  "credentialName", credential.credentialName())));
    });
  }

  public CredentialView setCredentialBudget(
      UUID actorUserId,
      UUID workspaceId,
      UUID credentialId,
      com.yippilo.studio.domain.provider.BudgetScope scope,
      UUID targetId,
      com.yippilo.studio.domain.provider.BudgetPeriod period,
      BigDecimal amount,
      String currency) {
    WorkspaceAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    ProviderCredential credential = requireCredential(workspaceId, credentialId);
    com.yippilo.studio.domain.provider.BudgetScope effectiveScope =
        scope == null ? com.yippilo.studio.domain.provider.BudgetScope.CREDENTIAL : scope;
    UUID effectiveTarget =
        switch (effectiveScope) {
          case CREDENTIAL -> targetId == null ? credential.id() : targetId;
          case WORKSPACE -> targetId == null ? null : workspaceId;
          case SERIES -> targetId;
        };
    if (effectiveScope == com.yippilo.studio.domain.provider.BudgetScope.CREDENTIAL
        && !effectiveTarget.equals(credential.id())) {
      throw ApplicationException.validation(
          "INVALID_BUDGET_TARGET", "Credential budgets target this credential.");
    }
    budgetService.setBudget(
        actorUserId,
        workspaceId,
        new BudgetService.BudgetCommand(effectiveScope, effectiveTarget, period, amount, currency));
    return toView(credential);
  }

  private CredentialView toView(ProviderCredential credential) {
    return toView(credential, null);
  }

  private CredentialView toView(ProviderCredential credential, String validationDetail) {
    BigDecimal monthlyBudget =
        budgetService
            .credentialMonthlyBudget(credential.workspaceId(), credential.id())
            .map(com.yippilo.studio.domain.provider.BudgetLimit::amount)
            .orElse(BigDecimal.ZERO);
    BigDecimal spent = budgetService.credentialSpentThisMonth(credential.id());
    return new CredentialView(credential, monthlyBudget, spent, validationDetail);
  }

  private ProviderAdapter requireAdapter(Provider provider) {
    return adapterRegistry
        .find(provider.providerCode())
        .orElseThrow(() ->
            ApplicationException.providerUnavailable(
                "PROVIDER_ADAPTER_NOT_FOUND",
                "No adapter is registered for provider code " + provider.providerCode() + "."));
  }

  private ProviderCredential requireEnabledCredential(UUID workspaceId, UUID providerId) {
    return pickCredential(credentialRepository.listByWorkspaceAndProvider(workspaceId, providerId))
        .orElseThrow(() ->
            ApplicationException.validation(
                "CREDENTIAL_REQUIRED",
                "Add and validate an enabled credential for this provider first."));
  }

  private Optional<ProviderCredential> pickCredential(List<ProviderCredential> credentials) {
    List<ProviderCredential> enabled =
        credentials.stream().filter(ProviderCredential::enabled).toList();
    return enabled.stream()
        .filter(credential -> credential.validationStatus() == ValidationStatus.VALID)
        .max(
            Comparator.comparing(
                ProviderCredential::lastValidatedAt,
                Comparator.nullsFirst(Comparator.naturalOrder())))
        .or(() ->
            enabled.stream()
                .filter(credential -> credential.validationStatus() == ValidationStatus.UNVALIDATED)
                .findFirst());
  }

  private CredentialContext credentialContext(Provider provider, ProviderCredential credential) {
    String apiKey = decryptSecret(provider, credential);
    return new CredentialContext(toUri(provider.baseUrl()), apiKey, 60);
  }

  private String decryptSecret(Provider provider, ProviderCredential credential) {
    try {
      return secretCipher.decrypt(
          credential.encryptedSecret(),
          credential.encryptionKeyVersion(),
          associatedData(credential.workspaceId(), provider.id()));
    } catch (SecretCipherUnavailableException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new ApplicationException(
          "CREDENTIAL_DECRYPTION_FAILED",
          ErrorCategory.INTERNAL,
          "Stored credential could not be decrypted with the configured key material.",
          exception);
    }
  }

  private static String associatedData(UUID workspaceId, UUID providerId) {
    return workspaceId + "|" + providerId;
  }

  private ProviderCredential requireCredential(UUID workspaceId, UUID credentialId) {
    return credentialRepository
        .findById(credentialId)
        .filter(credential -> credential.workspaceId().equals(workspaceId))
        .orElseThrow(() ->
            ApplicationException.notFound(
                "CREDENTIAL_NOT_FOUND", "Credential not found in this workspace."));
  }

  private static String validateApiKey(String apiKey) {
    if (apiKey == null || apiKey.isBlank()) {
      throw ApplicationException.validation("INVALID_API_KEY", "API key must not be blank.");
    }
    String trimmed = apiKey.strip();
    if (trimmed.length() < 8 || trimmed.length() > 4096) {
      throw ApplicationException.validation(
          "INVALID_API_KEY", "API key length must be between 8 and 4096 characters.");
    }
    for (int index = 0; index < trimmed.length(); index++) {
      char character = trimmed.charAt(index);
      if (Character.isWhitespace(character) || Character.isISOControl(character)) {
        throw ApplicationException.validation(
            "INVALID_API_KEY", "API key must not contain whitespace or control characters.");
      }
    }
    return trimmed;
  }

  private static List<Capability> parseCapabilities(List<String> values) {
    if (values == null || values.isEmpty()) {
      return List.of();
    }
    Set<Capability> capabilities = new LinkedHashSet<>();
    for (String value : values) {
      if (value == null || value.isBlank()) {
        continue;
      }
      try {
        capabilities.add(Capability.valueOf(value.trim().toUpperCase(Locale.ROOT)));
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation("INVALID_CAPABILITY", "Unknown capability: " + value);
      }
    }
    return List.copyOf(capabilities);
  }

  private static AuthType parseAuthType(String value) {
    if (value == null || value.isBlank()) {
      return AuthType.API_KEY;
    }
    try {
      return AuthType.valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_AUTH_TYPE", "Unknown auth type: " + value);
    }
  }

  private static URI toUri(String value) {
    try {
      return URI.create(value);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_PROVIDER", "Invalid provider URL.");
    }
  }

  private static String safeMessage(Throwable throwable, String fallback) {
    String message = throwable.getMessage();
    if (message == null || message.isBlank()) {
      return fallback;
    }
    return message.length() > 300 ? message.substring(0, 300) : message;
  }
}
