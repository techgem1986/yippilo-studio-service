package com.yippilo.studio.adapters.provider;

import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.model;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.requireSuccess;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.resolve;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.timeout;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.DiscoveredModel;
import com.yippilo.studio.application.provider.ai.HealthCheckResult;
import com.yippilo.studio.application.provider.ai.ModelDiscovery;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * OpenRouter adapter (SRS §4.2 initial provider matrix). Uses the OpenAI-compatible endpoints with
 * remote model discovery and pricing metadata, and exposes the credits endpoint for balance
 * snapshots (FR-AI-011).
 */
@Component
public class OpenRouterProviderAdapter extends OpenAiCompatibleProviderAdapter {

  public OpenRouterProviderAdapter(ProviderHttpTransport transport) {
    super(transport);
  }

  @Override
  public String providerCode() {
    return "openrouter";
  }

  @Override
  public String displayName() {
    return "OpenRouter";
  }

  @Override
  public String vendor() {
    return "OpenRouter";
  }

  @Override
  public String defaultBaseUrl() {
    return "https://openrouter.ai/api/v1";
  }

  @Override
  public boolean customEndpoint() {
    return false;
  }

  @Override
  public Set<Capability> supportedCapabilities() {
    return Set.of(Capability.TEXT, Capability.IMAGE);
  }

  @Override
  public List<DiscoveredModel> staticCatalogModels() {
    Map<String, Object> textPricing =
        Map.of(
            "inputPer1k",
            0.00015,
            "outputPer1k",
            0.0006,
            "currency",
            "USD",
            "note",
            "static catalog snapshot; verify current pricing");
    Map<String, Object> imagePricing =
        Map.of(
            "perImage", 0.04,
            "currency", "USD",
            "note", "static catalog snapshot; verify current pricing");
    return List.of(
        model(
            "openai/gpt-4o-mini",
            "GPT-4o mini",
            Capability.TEXT,
            CapabilitiesSource.STATIC_CATALOG,
            textPricing,
            null),
        model(
            "google/gemini-2.5-flash",
            "Gemini 2.5 Flash",
            Capability.TEXT,
            CapabilitiesSource.STATIC_CATALOG,
            textPricing,
            null),
        model(
            "black-forest-labs/flux-1.1-pro",
            "FLUX 1.1 Pro",
            Capability.IMAGE,
            CapabilitiesSource.STATIC_CATALOG,
            imagePricing,
            null));
  }

  @Override
  public ModelDiscovery discoverModels(CredentialContext context) {
    try {
      ProviderHttpTransport.Response response =
          transport.get(
              resolve(context, "/models"), ProviderJson.bearer(context.apiKey()), timeout(context));
      requireSuccess(response, "model discovery");
      JsonNode root = ProviderJson.parse(response.text());
      JsonNode data = ProviderJson.node(root, "data");
      List<DiscoveredModel> models = new ArrayList<>();
      if (data != null && data.isArray()) {
        for (int index = 0; index < data.size(); index++) {
          DiscoveredModel parsed = parseModel(data.get(index));
          if (parsed != null) {
            models.add(parsed);
          }
        }
      }
      return models.isEmpty()
          ? ModelDiscovery.staticCatalog(staticCatalogModels())
          : ModelDiscovery.remote(models);
    } catch (ProviderCallException exception) {
      if (!staticCatalogModels().isEmpty()) {
        return ModelDiscovery.staticCatalog(staticCatalogModels());
      }
      throw exception;
    }
  }

  private DiscoveredModel parseModel(JsonNode item) {
    String externalId = ProviderJson.text(item, "id");
    if (externalId == null || externalId.isBlank()) {
      return null;
    }
    String displayName = ProviderJson.text(item, "name");
    List<Capability> capabilities = capabilitiesFromModality(item);
    if (capabilities.isEmpty() || !supportedCapabilities().containsAll(capabilities)) {
      capabilities =
          switch (ProviderAdapterSupport.capabilityForName(externalId)) {
            case IMAGE -> List.of(Capability.IMAGE);
            default -> List.of(Capability.TEXT);
          };
    }
    Map<String, Object> pricing = pricingFrom(item);
    Capability modelType = capabilities.get(0);
    return new DiscoveredModel(
        externalId,
        displayName == null || displayName.isBlank() ? externalId : displayName,
        modelType,
        capabilities,
        CapabilitiesSource.DISCOVERED,
        pricing,
        null);
  }

  private List<Capability> capabilitiesFromModality(JsonNode item) {
    JsonNode architecture = ProviderJson.node(item, "architecture");
    String modality = ProviderJson.text(architecture, "modality");
    if (modality == null || !modality.contains("->")) {
      return List.of();
    }
    String output = modality.substring(modality.indexOf("->") + 2);
    List<Capability> capabilities = new ArrayList<>();
    if (output.contains("text")) {
      capabilities.add(Capability.TEXT);
    }
    if (output.contains("image")) {
      capabilities.add(Capability.IMAGE);
    }
    return capabilities;
  }

  private Map<String, Object> pricingFrom(JsonNode item) {
    JsonNode pricingNode = ProviderJson.node(item, "pricing");
    Map<String, Object> pricing = new LinkedHashMap<>();
    BigDecimal promptPerToken = ProviderJson.decimal(pricingNode, "prompt");
    BigDecimal completionPerToken = ProviderJson.decimal(pricingNode, "completion");
    BigDecimal image = ProviderJson.decimal(pricingNode, "image");
    if (promptPerToken != null) {
      pricing.put("inputPer1k", promptPerToken.multiply(BigDecimal.valueOf(1000)));
    }
    if (completionPerToken != null) {
      pricing.put("outputPer1k", completionPerToken.multiply(BigDecimal.valueOf(1000)));
    }
    if (image != null && image.signum() > 0) {
      pricing.put("perImage", image);
    }
    if (!pricing.isEmpty()) {
      pricing.put("currency", "USD");
      pricing.put("note", "pricing reported by OpenRouter /models snapshot");
    }
    return pricing;
  }

  @Override
  public Optional<HealthCheckResult.ProviderBalance> fetchBalance(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/credits"), ProviderJson.bearer(context.apiKey()), timeout(context));
    if (!response.success()) {
      return Optional.empty();
    }
    JsonNode data = ProviderJson.node(ProviderJson.parse(response.text()), "data");
    BigDecimal total = ProviderJson.decimal(data, "total_credits");
    BigDecimal usage = ProviderJson.decimal(data, "total_usage");
    if (total == null || usage == null) {
      return Optional.empty();
    }
    return Optional.of(
        new HealthCheckResult.ProviderBalance(
            total.subtract(usage).max(BigDecimal.ZERO), "credits", "USD", "OpenRouter credits"));
  }
}
