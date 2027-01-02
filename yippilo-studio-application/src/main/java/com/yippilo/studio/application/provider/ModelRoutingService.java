package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderAdapterRegistry;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.ModelRepository;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.provider.port.TaskMappingRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.provider.ProviderModel;
import com.yippilo.studio.domain.provider.TaskMapping;
import com.yippilo.studio.domain.provider.TaskType;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Task-to-model routing and model enablement (FR-AI-006..009, FR-WS-004). Models are owned by the
 * user that discovered them, so every lookup here is user-scoped. Routing only accepts enabled
 * models whose provider declares the task's capability and whose user credential has been
 * validated: the user must test a key before it becomes a default (SRS §8.2). Fallbacks are
 * explicit and are never applied silently.
 */
public final class ModelRoutingService {

  private static final Set<String> PRICE_KEYS =
      Set.of("inputPer1k", "outputPer1k", "perImage", "perSecond", "per1kChars", "perMinute");
  private static final BigDecimal MAX_PRICE = BigDecimal.valueOf(1000);

  /** A resolved model/provider pair for a task. */
  public record RouteTarget(ProviderModel model, Provider provider) {}

  /** Primary route plus an optional explicitly configured fallback. */
  public record ResolvedRoute(
      TaskType task, TaskMapping mapping, RouteTarget primary, RouteTarget fallback) {}

  /** Command for updating a task mapping; null modelId clears routing explicitly. */
  public record TaskMappingCommand(
      String task,
      UUID modelId,
      UUID fallbackModelId,
      Integer timeoutSeconds,
      Integer maxRetries) {}

  private final TaskMappingRepository taskMappingRepository;
  private final ModelRepository modelRepository;
  private final ProviderRepository providerRepository;
  private final CredentialRepository credentialRepository;
  private final ProviderAdapterRegistry adapterRegistry;
  private final AdminGuard adminGuard;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final Clock clock;

  public ModelRoutingService(
      TaskMappingRepository taskMappingRepository,
      ModelRepository modelRepository,
      ProviderRepository providerRepository,
      CredentialRepository credentialRepository,
      ProviderAdapterRegistry adapterRegistry,
      AdminGuard adminGuard,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock) {
    this.taskMappingRepository = taskMappingRepository;
    this.modelRepository = modelRepository;
    this.providerRepository = providerRepository;
    this.credentialRepository = credentialRepository;
    this.adapterRegistry = adapterRegistry;
    this.adminGuard = adminGuard;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.clock = clock;
  }

  private ProviderAdapter requireAdapter(Provider provider) {
    return adapterRegistry
        .find(provider.providerCode())
        .orElseThrow(() ->
            ApplicationException.providerUnavailable(
                "PROVIDER_ADAPTER_NOT_FOUND",
                "No adapter is registered for provider code " + provider.providerCode() + "."));
  }

  /** Models discovered inside the user; other users' models are never listed. */
  public List<ProviderModel> listModels(UUID actorUserId, UUID userId) {
    adminGuard.requireAdmin(actorUserId);
    return modelRepository.listAll();
  }

  public ProviderModel setModelEnabled(
      UUID actorUserId, UUID userId, UUID modelId, boolean enabled) {
    adminGuard.requireAdmin(actorUserId);
    ProviderModel model = requireModel(userId, modelId);
    transactions.inTransaction(() -> {
      modelRepository.updateEnabled(modelId, enabled, clock.instant());
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "MODEL_ENABLED_CHANGED",
              "provider_model",
              modelId.toString(),
              Map.of("enabled", enabled, "externalModelId", model.externalModelId())));
    });
    return model.withEnabled(enabled);
  }

  /**
   * Operator override of a model's capabilities (FR-AI-006). The provider adapter's discovery
   * heuristic only claims what the provider listing states; an admin may explicitly tag a model
   * (for example a vision-capable Gemini model that can also generate images). The capability must
   * be one the owning provider adapter actually implements.
   */
  public ProviderModel setModelCapabilities(
      UUID actorUserId, UUID userId, UUID modelId, List<Capability> requested) {
    adminGuard.requireAdmin(actorUserId);
    ProviderModel model = requireModel(userId, modelId);
    Provider provider = requireProvider(userId, model.providerId());
    ProviderAdapter adapter = requireAdapter(provider);
    if (requested == null || requested.isEmpty()) {
      throw ApplicationException.validation(
          "INVALID_CAPABILITIES", "At least one capability is required.");
    }
    List<Capability> distinct = requested.stream().distinct().toList();
    List<Capability> unsupported =
        distinct.stream()
            .filter(capability -> !adapter.supportedCapabilities().contains(capability))
            .toList();
    if (!unsupported.isEmpty()) {
      throw ApplicationException.validation(
          "UNSUPPORTED_CAPABILITY",
          "Provider " + provider.providerCode() + " does not support: " + unsupported);
    }
    Capability primary = distinct.contains(model.modelType()) ? model.modelType() : distinct.get(0);
    transactions.inTransaction(() -> {
      modelRepository.updateCapabilities(modelId, primary, distinct, clock.instant());
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "MODEL_CAPABILITIES_UPDATED",
              "provider_model",
              modelId.toString(),
              Map.of(
                  "externalModelId", model.externalModelId(),
                  "capabilities", distinct.stream().map(Enum::name).toList())));
    });
    return new ProviderModel(
        model.id(),
        model.providerId(),
        model.externalModelId(),
        model.displayName(),
        primary,
        distinct,
        CapabilitiesSource.CONFIGURED,
        model.pricing(),
        model.enabled(),
        model.latencyMs(),
        model.discoveredAt());
  }

  /**
   * Admin-entered USD prices used for cost estimates. They replace the discovered prices and survive
   * re-discovery; an empty map restores the discovered ones.
   */
  public ProviderModel setModelPricing(
      UUID actorUserId, UUID userId, UUID modelId, Map<String, BigDecimal> prices) {
    adminGuard.requireAdmin(actorUserId);
    ProviderModel model = requireModel(userId, modelId);
    Map<String, Object> override = new HashMap<>();
    for (var entry : (prices == null ? Map.<String, BigDecimal>of() : prices).entrySet()) {
      BigDecimal value = entry.getValue();
      if (!PRICE_KEYS.contains(entry.getKey())
          || value == null
          || value.signum() < 0
          || value.compareTo(MAX_PRICE) > 0) {
        throw ApplicationException.validation(
            "INVALID_PRICE",
            "Prices must be between 0 and " + MAX_PRICE + " for one of " + PRICE_KEYS + ".");
      }
      override.put(entry.getKey(), value);
    }
    if (!override.isEmpty()) {
      override.put("currency", "USD");
      override.put("source", "manual");
    }
    transactions.inTransaction(() -> {
      modelRepository.updatePriceOverride(
          modelId, override.isEmpty() ? null : override, clock.instant());
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "MODEL_PRICING_UPDATED",
              "provider_model",
              modelId.toString(),
              Map.of("externalModelId", model.externalModelId(), "pricing", override)));
    });
    return requireModel(userId, modelId);
  }

  public List<TaskMapping> listMappings(UUID userId) {
    Map<String, TaskMapping> stored = new HashMap<>();
    for (TaskMapping mapping : taskMappingRepository.listAll()) {
      stored.put(mapping.task().name(), mapping);
    }
    List<UUID> modelIds =
        stored.values().stream()
            .flatMap(
                mapping -> java.util.stream.Stream.of(mapping.modelId(), mapping.fallbackModelId()))
            .filter(Objects::nonNull)
            .toList();
    Map<UUID, ProviderModel> models = new HashMap<>();
    for (ProviderModel model : modelRepository.listByIds(modelIds)) {
      models.put(model.id(), model);
    }
    List<TaskMapping> result = new ArrayList<>();
    for (TaskType task : TaskType.values()) {
      TaskMapping mapping = stored.get(task.name());
      if (mapping == null) {
        result.add(TaskMapping.unconfigured(task));
        continue;
      }
      ProviderModel model = mapping.modelId() == null ? null : models.get(mapping.modelId());
      result.add(
          new TaskMapping(
              task,
              model == null ? null : model.providerId(),
              mapping.modelId(),
              mapping.fallbackModelId(),
              mapping.timeoutSeconds(),
              mapping.maxRetries()));
    }
    return result;
  }

  public TaskMapping updateMapping(UUID actorUserId, UUID userId, TaskMappingCommand command) {
    adminGuard.requireAdmin(actorUserId);
    TaskType task =
        TaskType.parse(command.task())
            .orElseThrow(() ->
                ApplicationException.validation(
                    "INVALID_TASK", "Unknown generation task: " + command.task()));
    TaskMapping existing =
        taskMappingRepository
            .findByTask(task.name())
            .orElseGet(() -> TaskMapping.unconfigured(task));
    int timeoutSeconds =
        command.timeoutSeconds() == null ? existing.timeoutSeconds() : command.timeoutSeconds();
    int maxRetries = command.maxRetries() == null ? existing.maxRetries() : command.maxRetries();

    if (command.modelId() == null) {
      if (command.fallbackModelId() != null) {
        throw ApplicationException.validation(
            "FALLBACK_REQUIRES_PRIMARY", "Configure a primary model before a fallback model.");
      }
      return persist(
          actorUserId, userId, TaskMapping.unconfigured(task), timeoutSeconds, maxRetries, null);
    }

    ProviderModel primaryModel = requireModel(userId, command.modelId());
    Provider primaryProvider = validateRouteTarget(task, primaryModel, userId);
    ProviderModel fallbackModel = null;
    if (command.fallbackModelId() != null) {
      fallbackModel = requireModel(userId, command.fallbackModelId());
      validateRouteTarget(task, fallbackModel, userId);
    }
    UUID fallbackId = fallbackModel == null ? null : fallbackModel.id();
    TaskMapping mapping =
        buildMapping(task, primaryProvider, primaryModel, fallbackId, timeoutSeconds, maxRetries);
    return persist(actorUserId, userId, mapping, timeoutSeconds, maxRetries, primaryModel);
  }

  private TaskMapping buildMapping(
      TaskType task,
      Provider provider,
      ProviderModel model,
      UUID fallbackId,
      int timeoutSeconds,
      int maxRetries) {
    try {
      return new TaskMapping(
          task, provider.id(), model.id(), fallbackId, timeoutSeconds, maxRetries);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_TASK_MAPPING", exception.getMessage());
    }
  }

  private TaskMapping persist(
      UUID actorUserId,
      UUID userId,
      TaskMapping mapping,
      int timeoutSeconds,
      int maxRetries,
      ProviderModel primaryModel) {
    TaskMapping stored;
    try {
      stored =
          new TaskMapping(
              mapping.task(),
              mapping.providerId(),
              mapping.modelId(),
              mapping.fallbackModelId(),
              timeoutSeconds,
              maxRetries);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_TASK_MAPPING", exception.getMessage());
    }
    transactions.inTransaction(() -> {
      taskMappingRepository.upsert(stored);
      Map<String, Object> detail = new HashMap<>();
      detail.put("task", stored.task().name());
      detail.put("modelId", stored.modelId() == null ? "" : stored.modelId().toString());
      detail.put(
          "fallbackModelId",
          stored.fallbackModelId() == null ? "" : stored.fallbackModelId().toString());
      detail.put("timeoutSeconds", stored.timeoutSeconds());
      detail.put("maxRetries", stored.maxRetries());
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "TASK_MAPPING_UPDATED",
              "task_mapping",
              stored.task().name(),
              detail));
    });
    return stored;
  }

  private ProviderModel requireModel(UUID userId, UUID modelId) {
    return modelRepository
        .findById(modelId)
        .orElseThrow(() -> ApplicationException.notFound("MODEL_NOT_FOUND", "Model not found."));
  }

  private Provider requireProvider(UUID userId, UUID providerId) {
    return providerRepository
        .findById(providerId)
        .orElseThrow(
            () -> ApplicationException.notFound("PROVIDER_NOT_FOUND", "Provider not found."));
  }

  private Provider validateRouteTarget(TaskType task, ProviderModel model, UUID userId) {
    if (!model.enabled()) {
      throw ApplicationException.validation(
          "MODEL_DISABLED", "Model " + model.externalModelId() + " is disabled.");
    }
    Capability capability = task.requiredCapability();
    if (!model.supports(capability)) {
      throw ApplicationException.validation(
          "MODEL_CAPABILITY_MISMATCH",
          "Model " + model.externalModelId() + " does not support " + capability + ".");
    }
    Provider provider = requireProvider(userId, model.providerId());
    if (!provider.enabled()) {
      throw ApplicationException.validation(
          "PROVIDER_DISABLED", "Provider " + provider.providerName() + " is disabled.");
    }
    if (!provider.supports(capability)) {
      throw ApplicationException.validation(
          "PROVIDER_CAPABILITY_UNSUPPORTED",
          "Provider " + provider.providerName() + " does not support " + capability + ".");
    }
    boolean validated =
        credentialRepository.listByProvider(provider.id()).stream()
            .anyMatch(credential ->
                credential.enabled()
                    && credential.validationStatus()
                        == com.yippilo.studio.domain.provider.ValidationStatus.VALID);
    if (!validated) {
      throw ApplicationException.conflict(
          "CREDENTIAL_NOT_VALIDATED",
          "Add and validate a credential for "
              + provider.providerName()
              + " before routing tasks to its models.");
    }
    return provider;
  }

  /** Resolves the configured primary/fallback models for a task at generation time. */
  public ResolvedRoute resolve(UUID userId, TaskType task) {
    TaskMapping mapping =
        taskMappingRepository
            .findByTask(task.name())
            .orElseGet(() -> TaskMapping.unconfigured(task));
    if (!mapping.hasPrimary()) {
      throw ApplicationException.conflict(
          "TASK_MODEL_NOT_CONFIGURED",
          "No default model is configured for "
              + task
              + ". Configure routing in the provider hub.");
    }
    RouteTarget primary = resolveTarget(userId, mapping.modelId());
    RouteTarget fallback =
        mapping.hasFallback() ? resolveTarget(userId, mapping.fallbackModelId()) : null;
    return new ResolvedRoute(task, mapping, primary, fallback);
  }

  private RouteTarget resolveTarget(UUID userId, UUID modelId) {
    ProviderModel model =
        modelRepository
            .findById(modelId)
            .orElseThrow(() ->
                ApplicationException.conflict(
                    "MODEL_NOT_FOUND", "Routed model no longer exists: " + modelId));
    Provider provider =
        providerRepository
            .findById(model.providerId())
            .orElseThrow(() ->
                ApplicationException.conflict(
                    "PROVIDER_NOT_FOUND", "Routed provider no longer exists."));
    return new RouteTarget(model, provider);
  }
}
