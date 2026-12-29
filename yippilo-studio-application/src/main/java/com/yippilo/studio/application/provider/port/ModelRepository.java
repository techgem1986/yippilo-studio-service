package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.ProviderModel;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Workspace-owned provider models (FR-WS-004): discovery, enablement and capabilities per tenant.
 */
public interface ModelRepository {

  List<ProviderModel> listByWorkspace(UUID workspaceId);

  List<ProviderModel> listByProvider(UUID workspaceId, UUID providerId);

  List<ProviderModel> listByIds(UUID workspaceId, Collection<UUID> ids);

  Optional<ProviderModel> findById(UUID workspaceId, UUID id);

  /** Upserts discovered models by (providerId, externalModelId), preserving the enabled flag. */
  void upsertDiscovered(UUID workspaceId, UUID providerId, List<ProviderModel> models);

  void updateEnabled(UUID workspaceId, UUID id, boolean enabled, Instant now);

  /** Replaces a model's capabilities and primary type (operator capability override). */
  void updateCapabilities(
      UUID workspaceId, UUID id, Capability modelType, List<Capability> capabilities, Instant now);
}
