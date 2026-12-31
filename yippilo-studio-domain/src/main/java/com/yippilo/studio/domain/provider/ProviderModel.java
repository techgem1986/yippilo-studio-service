package com.yippilo.studio.domain.provider;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A model exposed by a platform provider (SRS §6.2 provider_models). Capabilities are the source of
 * truth for routing: a provider/model never claims a modality it does not declare.
 */
public record ProviderModel(
    UUID id,
    UUID providerId,
    String externalModelId,
    String displayName,
    Capability modelType,
    List<Capability> capabilities,
    CapabilitiesSource capabilitiesSource,
    Map<String, Object> pricing,
    boolean enabled,
    Integer latencyMs,
    Instant discoveredAt) {

  public ProviderModel {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(providerId, "providerId");
    if (externalModelId == null || externalModelId.isBlank() || externalModelId.length() > 200) {
      throw new IllegalArgumentException("externalModelId must be 1..200 characters");
    }
    externalModelId = externalModelId.trim();
    if (displayName == null || displayName.isBlank() || displayName.length() > 200) {
      throw new IllegalArgumentException("displayName must be 1..200 characters");
    }
    displayName = displayName.trim();
    Objects.requireNonNull(modelType, "modelType");
    if (capabilities == null || capabilities.isEmpty()) {
      throw new IllegalArgumentException("capabilities must not be empty");
    }
    capabilities = List.copyOf(capabilities.stream().distinct().toList());
    Objects.requireNonNull(capabilitiesSource, "capabilitiesSource");
    pricing = pricing == null ? Map.of() : Map.copyOf(pricing);
    if (latencyMs != null && latencyMs < 0) {
      throw new IllegalArgumentException("latencyMs must be >= 0");
    }
    Objects.requireNonNull(discoveredAt, "discoveredAt");
  }

  public boolean supports(Capability capability) {
    return capabilities.contains(capability);
  }

  public ProviderModel withEnabled(boolean newEnabled) {
    return new ProviderModel(
        id,
        providerId,
        externalModelId,
        displayName,
        modelType,
        capabilities,
        capabilitiesSource,
        pricing,
        newEnabled,
        latencyMs,
        discoveredAt);
  }
}
