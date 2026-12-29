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
import java.util.UUID;

/**
 * Seeds the built-in provider catalog into one workspace (FR-AI-001, FR-WS-004). Provider rows are
 * workspace-owned, so the catalog is provisioned when a workspace is created and topped up at
 * startup. Only static, public endpoints are seeded; custom OpenAI-compatible endpoints are
 * registered by a workspace admin.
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
   * Inserts the built-in catalog entries that this workspace does not have yet (idempotent).
   *
   * @return the number of inserted rows
   */
  public int seedForWorkspace(UUID workspaceId) {
    int inserted = 0;
    Instant now = clock.instant();
    for (ProviderAdapter adapter : adapterRegistry.all()) {
      if (adapter.customEndpoint()
          || providerRepository.existsByCode(workspaceId, adapter.providerCode())
          || providerRepository.existsRemoval(workspaceId, adapter.providerCode())) {
        // Built-in codes a workspace removed stay removed until they are re-registered.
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
                workspaceId,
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
