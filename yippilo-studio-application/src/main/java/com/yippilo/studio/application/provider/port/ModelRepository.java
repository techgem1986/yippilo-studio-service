package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.ProviderModel;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ModelRepository {

  List<ProviderModel> listAll();

  List<ProviderModel> listByProvider(UUID providerId);

  List<ProviderModel> listByIds(Collection<UUID> ids);

  Optional<ProviderModel> findById(UUID id);

  /** Upserts discovered models by (providerId, externalModelId), preserving the enabled flag. */
  void upsertDiscovered(UUID providerId, List<ProviderModel> models);

  void updateEnabled(UUID id, boolean enabled, java.time.Instant now);

  /** Replaces a model's capabilities and primary type (operator capability override). */
  void updateCapabilities(
      UUID id,
      com.yippilo.studio.domain.provider.Capability modelType,
      List<com.yippilo.studio.domain.provider.Capability> capabilities,
      java.time.Instant now);
}
