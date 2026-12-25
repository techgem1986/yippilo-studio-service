package com.yippilo.studio.application.provider.ai;

import java.util.List;
import java.util.Optional;

/** Registry of provider adapters keyed by provider code. */
public final class ProviderAdapterRegistry {

  private final List<ProviderAdapter> adapters;

  public ProviderAdapterRegistry(List<ProviderAdapter> adapters) {
    this.adapters = List.copyOf(adapters);
  }

  public List<ProviderAdapter> all() {
    return adapters;
  }

  public Optional<ProviderAdapter> find(String providerCode) {
    if (providerCode == null) {
      return Optional.empty();
    }
    return adapters.stream()
        .filter(adapter -> adapter.providerCode().equals(providerCode))
        .findFirst();
  }
}
