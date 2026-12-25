package com.yippilo.studio.application.provider.ai;

import com.yippilo.studio.domain.provider.Capability;
import java.util.List;
import java.util.Set;

/**
 * Provider integration metadata and non-generation operations (validation, discovery, health).
 * Capability-specific generation ports ({@link TextGenerationProvider}, …) are implemented as
 * additional interfaces only when the adapter truly supports that modality (SRS §5.4).
 */
public interface ProviderAdapter {

  String providerCode();

  String displayName();

  String vendor();

  String defaultBaseUrl();

  /** True when this adapter targets a user-supplied OpenAI-compatible endpoint. */
  boolean customEndpoint();

  /** The capabilities this adapter actually implements — never a superset. */
  Set<Capability> supportedCapabilities();

  CredentialValidationResult validate(CredentialContext context);

  ModelDiscovery discoverModels(CredentialContext context);

  HealthCheckResult health(CredentialContext context);

  /** Static catalog snapshot used when the provider has no remote model listing. */
  List<DiscoveredModel> staticCatalogModels();

  /** Balance probe for providers that expose a balance endpoint; empty when unsupported. */
  default java.util.Optional<HealthCheckResult.ProviderBalance> fetchBalance(
      CredentialContext context) {
    return java.util.Optional.empty();
  }
}
