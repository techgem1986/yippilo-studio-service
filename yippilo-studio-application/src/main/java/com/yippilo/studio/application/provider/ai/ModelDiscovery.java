package com.yippilo.studio.application.provider.ai;

import com.yippilo.studio.domain.provider.DiscoverySource;
import java.util.List;

/** Outcome of a model discovery run; source distinguishes remote API from a static catalog. */
public record ModelDiscovery(DiscoverySource source, List<DiscoveredModel> models) {

  public ModelDiscovery {
    models = models == null ? List.of() : List.copyOf(models);
  }

  public static ModelDiscovery remote(List<DiscoveredModel> models) {
    return new ModelDiscovery(DiscoverySource.REMOTE_API, models);
  }

  public static ModelDiscovery staticCatalog(List<DiscoveredModel> models) {
    return new ModelDiscovery(DiscoverySource.STATIC_CATALOG, models);
  }
}
