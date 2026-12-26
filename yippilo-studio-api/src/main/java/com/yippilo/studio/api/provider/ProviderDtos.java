package com.yippilo.studio.api.provider;

import com.yippilo.studio.application.provider.CredentialView;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.UsageQueryService;
import com.yippilo.studio.domain.provider.BudgetView;
import com.yippilo.studio.domain.provider.GenerationUsage;
import com.yippilo.studio.domain.provider.KeyRotationResult;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.provider.ProviderCredential;
import com.yippilo.studio.domain.provider.ProviderModel;
import com.yippilo.studio.domain.provider.TaskMapping;
import com.yippilo.studio.domain.shared.PageResult;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Request/response DTOs for the AI provider hub (SRS §7.2, OpenAPI Provider/Credential schemas).
 */
public final class ProviderDtos {

  private ProviderDtos() {}

  public record ProviderResponse(
      UUID id,
      String providerCode,
      String providerName,
      String vendor,
      String baseUrl,
      String authType,
      boolean enabled,
      boolean customEndpoint,
      List<String> supportedCapabilities,
      String health,
      Integer healthLatencyMs,
      Instant healthCheckedAt,
      String healthDetail,
      Instant createdAt) {

    public static ProviderResponse from(Provider provider) {
      return new ProviderResponse(
          provider.id(),
          provider.providerCode(),
          provider.providerName(),
          provider.vendor(),
          provider.baseUrl(),
          provider.authType().name(),
          provider.enabled(),
          provider.customEndpoint(),
          provider.supportedCapabilities().stream().map(Enum::name).toList(),
          provider.health().name(),
          provider.healthLatencyMs(),
          provider.healthCheckedAt(),
          provider.healthDetail(),
          provider.createdAt());
    }
  }

  public record RegisterProviderRequest(
      @NotBlank @Pattern(regexp = "^[a-z0-9_]{2,64}$") String providerCode,
      @NotBlank @Size(max = 120) String providerName,
      @Size(max = 120) String vendor,
      @NotBlank @Size(max = 2048) String baseUrl,
      @Pattern(regexp = "API_KEY|OAUTH") String authType,
      List<String> capabilities) {}

  public record UpdateProviderRequest(@Size(max = 2048) String baseUrl, Boolean enabled) {}

  public record ProviderHealthResponse(
      UUID providerId, String health, Integer latencyMs, Instant checkedAt, String detail) {

    public static ProviderHealthResponse from(ProviderHubService.ProviderHealth health) {
      return new ProviderHealthResponse(
          health.providerId(),
          health.health().name(),
          health.latencyMs(),
          health.checkedAt(),
          health.detail());
    }
  }

  public record ProviderModelResponse(
      UUID id,
      UUID providerId,
      String externalModelId,
      String displayName,
      String modelType,
      List<String> capabilities,
      String capabilitiesSource,
      Map<String, Object> pricing,
      boolean enabled,
      Integer latencyMs) {

    public static ProviderModelResponse from(ProviderModel model) {
      return new ProviderModelResponse(
          model.id(),
          model.providerId(),
          model.externalModelId(),
          model.displayName(),
          model.modelType().name(),
          model.capabilities().stream().map(Enum::name).toList(),
          model.capabilitiesSource().name(),
          model.pricing(),
          model.enabled(),
          model.latencyMs());
    }
  }

  public record ModelDiscoveryResponse(
      UUID providerId, String source, int discovered, List<ProviderModelResponse> models) {

    public static ModelDiscoveryResponse from(ProviderHubService.ModelDiscoveryResult result) {
      return new ModelDiscoveryResponse(
          result.providerId(),
          result.source().name(),
          result.discovered(),
          result.models().stream().map(ProviderModelResponse::from).toList());
    }
  }

  public record ToggleRequest(@NotNull Boolean enabled) {}

  public record CapabilitiesRequest(@NotEmpty List<String> capabilities) {}

  public record CredentialResponse(
      UUID id,
      UUID workspaceId,
      UUID providerId,
      String credentialName,
      String billingMode,
      String maskedSecret,
      String encryptionKeyVersion,
      String validationStatus,
      String validationDetail,
      Instant lastValidatedAt,
      boolean enabled,
      BigDecimal monthlyBudgetUsd,
      BigDecimal spentUsd) {

    public static CredentialResponse from(CredentialView view) {
      ProviderCredential credential = view.credential();
      return new CredentialResponse(
          credential.id(),
          credential.workspaceId(),
          credential.providerId(),
          credential.credentialName(),
          credential.billingMode().name(),
          credential.maskedSecret(),
          credential.encryptionKeyVersion(),
          credential.validationStatus().name(),
          view.validationDetail(),
          credential.lastValidatedAt(),
          credential.enabled(),
          view.monthlyBudgetUsd(),
          view.spentUsd());
    }
  }

  public record AddCredentialRequest(
      @NotNull UUID providerId,
      @NotBlank @Size(max = 120) String credentialName,
      @NotBlank @Pattern(regexp = "BYOK|MANAGED") String billingMode,
      @NotBlank @Size(min = 8, max = 4096) String apiKey,
      @DecimalMin("0") BigDecimal monthlyBudgetUsd) {}

  public record BudgetRequest(
      @Pattern(regexp = "WORKSPACE|CREDENTIAL|SERIES") String scope,
      UUID targetId,
      @Pattern(regexp = "DAILY|MONTHLY") String period,
      @NotNull @DecimalMin("0") BigDecimal amount,
      @NotBlank @Pattern(regexp = "[A-Za-z]{3}") String currency) {}

  public record BudgetResponse(
      UUID id,
      String scope,
      UUID targetId,
      String period,
      BigDecimal amount,
      String currency,
      BigDecimal spent) {

    public static BudgetResponse from(BudgetView view) {
      return new BudgetResponse(
          view.id(),
          view.scope().name(),
          view.targetId(),
          view.period().name(),
          view.amount(),
          view.currency(),
          view.spent());
    }
  }

  public record TaskMappingResponse(
      String task,
      UUID providerId,
      UUID modelId,
      UUID fallbackModelId,
      int timeoutSeconds,
      int maxRetries) {

    public static TaskMappingResponse from(TaskMapping mapping) {
      return new TaskMappingResponse(
          mapping.task().name(),
          mapping.providerId(),
          mapping.modelId(),
          mapping.fallbackModelId(),
          mapping.timeoutSeconds(),
          mapping.maxRetries());
    }
  }

  public record TaskMappingRequest(
      @NotBlank String task,
      UUID modelId,
      UUID fallbackModelId,
      @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(600)
          Integer timeoutSeconds,
      @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(5)
          Integer maxRetries) {}

  public record UsageRecordResponse(
      UUID id,
      UUID providerId,
      UUID modelId,
      String task,
      String billingMode,
      Integer inputTokens,
      Integer outputTokens,
      BigDecimal quantity,
      String unit,
      BigDecimal estimatedCost,
      BigDecimal actualCost,
      String costType,
      String currency,
      Instant createdAt) {

    public static UsageRecordResponse from(GenerationUsage usage) {
      return new UsageRecordResponse(
          usage.id(),
          usage.providerId(),
          usage.modelId(),
          usage.task().name(),
          usage.billingMode().name(),
          usage.inputTokens(),
          usage.outputTokens(),
          usage.quantity(),
          usage.unit(),
          usage.estimatedCost(),
          usage.actualCost(),
          usage.costType().name(),
          usage.currency(),
          usage.createdAt());
    }
  }

  public record UsageRecordPageResponse(
      List<UsageRecordResponse> items, int page, int size, long totalElements) {

    public static UsageRecordPageResponse from(PageResult<GenerationUsage> page) {
      return new UsageRecordPageResponse(
          page.items().stream().map(UsageRecordResponse::from).toList(),
          page.page(),
          page.size(),
          page.totalElements());
    }
  }

  public record UsageSummaryResponse(
      String from,
      String to,
      int requests,
      long inputTokens,
      long outputTokens,
      BigDecimal estimatedCostUsd,
      BigDecimal actualCostUsd,
      List<Map<String, Object>> byProvider) {

    public static UsageSummaryResponse from(UsageQueryService.UsageSummary summary) {
      List<Map<String, Object>> providers =
          summary.byProvider().stream()
              .map(row -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("providerId", row.providerId());
                item.put("requests", row.requests());
                item.put("inputTokens", row.inputTokens());
                item.put("outputTokens", row.outputTokens());
                item.put("estimatedCostUsd", row.estimatedCostUsd());
                item.put("actualCostUsd", row.actualCostUsd());
                return item;
              })
              .toList();
      return new UsageSummaryResponse(
          summary.from().toString(),
          summary.to().toString(),
          summary.requests(),
          summary.inputTokens(),
          summary.outputTokens(),
          summary.estimatedCostUsd(),
          summary.actualCostUsd(),
          providers);
    }
  }

  public record KeyRotationResponse(
      String previousKeyVersion, String activeKeyVersion, int reencryptedCredentials) {

    public static KeyRotationResponse from(KeyRotationResult result) {
      return new KeyRotationResponse(
          result.previousKeyVersion(), result.activeKeyVersion(), result.reencryptedCredentials());
    }
  }
}
