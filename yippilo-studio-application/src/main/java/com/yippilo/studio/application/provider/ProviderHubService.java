package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.identity.AdminGuard;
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
 * User provider registry, credential and model discovery use cases (FR-AI-001..006, FR-AI-014,
 * FR-AI-015, FR-BILL-001/002, FR-WS-004). Providers, their health snapshots and their discovered
 * models belong to exactly one user; nothing here reads or mutates another user's registry.
 * Registry mutations and credential changes require user ADMIN; reads, validation and health probes
 * require an active member. Secrets are encrypted with AAD bound to user+provider and only the
 * masked view ever leaves this service.
 */
public final class ProviderHubService {

  /** Command to register a provider entry backed by a registered adapter. */
  public record RegisterProviderCommand(
      String providerCode,
      String providerName,
      String vendor,
      String baseUrl,
      String authType,
      List<String> capabilities) {}

  /** Command to add a user credential. */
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
  private final AdminGuard adminGuard;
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
      AdminGuard adminGuard,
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
    this.adminGuard = adminGuard;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<Provider> listProviders(UUID userId) {
    return providerRepository.findAll();
  }

  /** Resolves a provider inside the user; another user's provider is a 404. */
  public Provider getProvider(UUID userId, UUID providerId) {
    return providerRepository
        .findById(providerId)
        .orElseThrow(
            () -> ApplicationException.notFound("PROVIDER_NOT_FOUND", "Provider not found."));
  }

  public Provider registerProvider(UUID actorUserId, UUID userId, RegisterProviderCommand command) {
    adminGuard.requireAdmin(actorUserId);
    String code = command.providerCode() == null ? "" : command.providerCode().trim();
    ProviderAdapter adapter =
        adapterRegistry
            .find(code)
            .orElseThrow(() ->
                ApplicationException.validation(
                    "UNSUPPORTED_PROVIDER_CODE",
                    "No adapter is registered for provider code '"
                        + code
                        + "'. Use a supported provider code."));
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
    if (providerRepository.existsByCode(code)) {
      throw ApplicationException.conflict(
          "PROVIDER_CODE_EXISTS", "A provider with code '" + code + "' already exists.");
    }
    transactions.inTransaction(() -> {
      providerRepository.insert(provider);
      auditPort.record(
          new AuditEntry(
              userId,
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
      UUID actorUserId, UUID userId, UUID providerId, String baseUrl, Boolean enabled) {
    adminGuard.requireAdmin(actorUserId);
    Provider existing = getProvider(userId, providerId);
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
                userId,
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
   * Deregisters/deletes a provider from the user registry (FR-AI-001, FR-WS-004). The caller must
   * be a user ADMIN. Providers, credentials and models are user-owned, so deletion only touches
   * this user: its credentials and discovered models cascade with the provider row and its task
   * routes are cleared. Other users keep their own registry untouched.
   */
  public void deleteProvider(UUID actorUserId, UUID userId, UUID providerId) {
    adminGuard.requireAdmin(actorUserId);
    Provider provider = getProvider(userId, providerId);
    transactions.inTransaction(() -> {
      taskMappingRepository.clearForProvider(providerId);
      providerRepository.deleteById(providerId);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "PROVIDER_DELETED",
              "provider",
              providerId.toString(),
              Map.of(
                  "providerCode", provider.providerCode(),
                  "customEndpoint", provider.customEndpoint())));
    });
  }

  public ModelDiscoveryResult discoverModels(UUID actorUserId, UUID userId, UUID providerId) {
    adminGuard.requireAdmin(actorUserId);
    Provider provider = getProvider(userId, providerId);
    ProviderAdapter adapter = requireAdapter(provider);
    ProviderCredential credential = requireEnabledCredential(userId, providerId);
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
              userId,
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

  public ProviderHealth checkHealth(UUID actorUserId, UUID userId, UUID providerId) {
    adminGuard.requireAdmin(actorUserId);
    Provider provider = getProvider(userId, providerId);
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
    List<ProviderCredential> credentials = credentialRepository.listByProvider(providerId);
    Optional<ProviderCredential> credential = pickCredential(credentials);
    if (credential.isEmpty()) {
      boolean hasEnabledCredential =
          credentials.stream().anyMatch(ProviderCredential::enabled);
      HealthStatus status = hasEnabledCredential ? HealthStatus.DOWN : HealthStatus.UNKNOWN;
      String detail =
          hasEnabledCredential
              ? "No enabled API key is usable. Validate or replace the key."
              : "Add an enabled API key to check provider health.";
      providerRepository.update(provider.withHealth(status, null, now, detail));
      return new ProviderHealth(providerId, status, null, now, detail);
    }
    HealthCheckResult result;
    try {
      CredentialContext context = credentialContext(provider, credential.get());
      endpointGuard.validateForCall(toUri(provider.baseUrl()));
      result = adapter.get().health(context);
      adapter
          .get()
          .fetchBalance(context)
          .ifPresent(balance -> persistBalance(userId, providerId, credential.get().id(), balance));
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
      UUID userId, UUID providerId, UUID credentialId, HealthCheckResult.ProviderBalance balance) {
    ProviderBalanceSnapshot snapshot =
        new ProviderBalanceSnapshot(
            idGenerator.nextId(),
            userId,
            providerId,
            credentialId,
            balance.balance(),
            balance.unit(),
            balance.currency(),
            balance.detail());
    balanceSnapshotRepository.insert(snapshot);
  }

  public List<CredentialView> listCredentials(UUID actorUserId, UUID userId) {
    adminGuard.requireAdmin(actorUserId);
    return credentialRepository.listAll().stream().map(this::toView).toList();
  }

  public CredentialView addCredential(UUID actorUserId, UUID userId, AddCredentialCommand command) {
    adminGuard.requireAdmin(actorUserId);
    Provider provider = getProvider(userId, command.providerId());
    String name = command.credentialName() == null ? "" : command.credentialName().trim();
    if (name.isEmpty() || name.length() > 120) {
      throw ApplicationException.validation(
          "INVALID_CREDENTIAL_NAME", "Credential name must be 1..120 characters.");
    }
    if (command.billingMode() != BillingMode.BYOK) {
      throw ApplicationException.validation(
          "INVALID_BILLING_MODE", "AI provider credentials must use BYOK.");
    }
    String apiKey = validateApiKey(command.apiKey());
    if (command.monthlyBudgetUsd() != null && command.monthlyBudgetUsd().signum() < 0) {
      throw ApplicationException.validation("INVALID_BUDGET", "Monthly budget must be >= 0.");
    }
    boolean duplicate =
        credentialRepository.listByProvider(provider.id()).stream()
            .anyMatch(credential -> credential.credentialName().equalsIgnoreCase(name));
    if (duplicate) {
      throw ApplicationException.conflict(
          "CREDENTIAL_NAME_EXISTS",
          "A credential with that name already exists for this provider in the user.");
    }
    SecretCipher.EncryptedSecret encrypted;
    try {
      encrypted = secretCipher.encrypt(apiKey, CredentialAad.platform(provider.id()));
    } catch (SecretCipherUnavailableException exception) {
      throw exception;
    }
    Instant now = clock.instant();
    ProviderCredential credential =
        new ProviderCredential(
            idGenerator.nextId(),
            null,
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
      auditPort.record(
          new AuditEntry(
              userId,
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

  public CredentialView validateCredential(UUID actorUserId, UUID userId, UUID credentialId) {
    adminGuard.requireAdmin(actorUserId);
    ProviderCredential credential = requireCredential(userId, credentialId);
    Provider provider = getProvider(userId, credential.providerId());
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
              userId,
              actorUserId,
              "CREDENTIAL_VALIDATED",
              "provider_credential",
              credentialId.toString(),
              Map.of("validationStatus", status.name())));
    });
    return toView(updated, result.detail());
  }

  public void deleteCredential(UUID actorUserId, UUID userId, UUID credentialId) {
    adminGuard.requireAdmin(actorUserId);
    ProviderCredential credential = requireCredential(userId, credentialId);
    transactions.inTransaction(() -> {
      budgetRepository.deleteCredentialBudgets(userId, credentialId);
      credentialRepository.deleteById(credentialId);
      auditPort.record(
          new AuditEntry(
              userId,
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
      UUID userId,
      UUID credentialId,
      com.yippilo.studio.domain.provider.BudgetScope scope,
      UUID targetId,
      com.yippilo.studio.domain.provider.BudgetPeriod period,
      BigDecimal amount,
      String currency) {
    adminGuard.requireAdmin(actorUserId);
    ProviderCredential credential = requireCredential(userId, credentialId);
    com.yippilo.studio.domain.provider.BudgetScope effectiveScope =
        scope == null ? com.yippilo.studio.domain.provider.BudgetScope.CREDENTIAL : scope;
    UUID effectiveTarget =
        switch (effectiveScope) {
          case CREDENTIAL -> targetId == null ? credential.id() : targetId;
          case USER -> targetId == null ? null : userId;
          case SERIES -> targetId;
        };
    if (effectiveScope == com.yippilo.studio.domain.provider.BudgetScope.CREDENTIAL
        && !effectiveTarget.equals(credential.id())) {
      throw ApplicationException.validation(
          "INVALID_BUDGET_TARGET", "Credential budgets target this credential.");
    }
    budgetService.setBudget(
        actorUserId,
        userId,
        new BudgetService.BudgetCommand(effectiveScope, effectiveTarget, period, amount, currency));
    return toView(credential);
  }

  private CredentialView toView(ProviderCredential credential) {
    return toView(credential, null);
  }

  private CredentialView toView(ProviderCredential credential, String validationDetail) {
    BigDecimal monthlyBudget = BigDecimal.ZERO;
    BigDecimal spent = budgetService.credentialSpentThisMonth(credential.id());
    return new CredentialView(credential, monthlyBudget, spent, validationDetail);
  }

  /**
   * True for the built-in adapter catalog entries. Built-in removals are tombstoned per user so
   * catalog seeding does not recreate them.
   */
  private ProviderAdapter requireAdapter(Provider provider) {
    return adapterRegistry
        .find(provider.providerCode())
        .orElseThrow(() ->
            ApplicationException.providerUnavailable(
                "PROVIDER_ADAPTER_NOT_FOUND",
                "No adapter is registered for provider code " + provider.providerCode() + "."));
  }

  private ProviderCredential requireEnabledCredential(UUID userId, UUID providerId) {
    return pickCredential(credentialRepository.listByProvider(providerId))
        .orElseThrow(() ->
            ApplicationException.validation(
                "CREDENTIAL_REQUIRED",
                "Add and validate an enabled credential for this provider first."));
  }

  /** The provider's active API key for billing reports; empty when none is usable. */
  Optional<CredentialContext> billingCredential(Provider provider) {
    return pickCredential(credentialRepository.listByProvider(provider.id()))
        .map(credential -> {
          CredentialContext context = credentialContext(provider, credential);
          endpointGuard.validateForCall(context.baseUrl());
          return context;
        });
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
          CredentialAad.forCredential(credential, provider.id()));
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

  private ProviderCredential requireCredential(UUID userId, UUID credentialId) {
    return credentialRepository
        .findById(credentialId)
        .orElseThrow(() ->
            ApplicationException.notFound(
                "CREDENTIAL_NOT_FOUND", "Credential not found in this user."));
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
