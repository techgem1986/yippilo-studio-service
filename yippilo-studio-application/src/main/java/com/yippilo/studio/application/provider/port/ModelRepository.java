package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.ProviderModel;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Platform provider models: discovery, enablement and capabilities for the shared registry. */
public interface ModelRepository {

  List<ProviderModel> listAll();

  List<ProviderModel> listByProvider(UUID providerId);

  List<ProviderModel> listByIds(Collection<UUID> ids);

  Optional<ProviderModel> findById(UUID id);

  /** Upserts discovered models by (providerId, externalModelId), preserving the enabled flag. */
  void upsertDiscovered(UUID providerId, List<ProviderModel> models);

  void updateEnabled(UUID id, boolean enabled, Instant now);

  /** Replaces a model's capabilities and primary type (operator capability override). */
  void updateCapabilities(
      UUID id, Capability modelType, List<Capability> capabilities, Instant now);

  /** Sets admin-entered prices that take precedence over discovered ones; {@code null} clears. */
  void updatePriceOverride(UUID id, Map<String, Object> pricing, Instant now);
}
