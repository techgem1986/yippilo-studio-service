package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderAdapterRegistry;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.domain.provider.AuthType;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import com.yippilo.studio.domain.provider.Provider;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Seeds the built-in provider catalog into the platform-wide registry (FR-AI-001). Provider rows
 * are global after the workspace removal, so the catalog is topped up once at startup. Only static,
 * public endpoints are seeded; custom OpenAI-compatible endpoints are registered by an
 * administrator.
 */
public final class ProviderCatalogSeeder {

  private final ProviderRepository providerRepository;
  private final ProviderAdapterRegistry adapterRegistry;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public ProviderCatalogSeeder(
      ProviderRepository providerRepository,
      ProviderAdapterRegistry adapterRegistry,
      IdGenerator idGenerator,
      Clock clock) {
    this.providerRepository = providerRepository;
    this.adapterRegistry = adapterRegistry;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  /**
   * Inserts the built-in catalog entries the platform registry does not have yet (idempotent).
   *
   * @return the number of inserted rows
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
}
