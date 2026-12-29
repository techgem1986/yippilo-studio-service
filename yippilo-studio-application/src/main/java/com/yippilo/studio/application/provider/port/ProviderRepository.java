package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.Provider;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Workspace-owned provider registry (FR-WS-004). Every query is scoped to one workspace: provider
 * rows, health snapshots and catalog registrations are never shared between workspaces.
 */
public interface ProviderRepository {

  List<Provider> findAllForWorkspace(UUID workspaceId);

  Optional<Provider> findById(UUID workspaceId, UUID id);

  Optional<Provider> findByCode(UUID workspaceId, String providerCode);

  boolean existsByCode(UUID workspaceId, String providerCode);

  void insert(Provider provider);

  void update(Provider provider);

  /** Deletes the workspace's provider row; its credentials and discovered models cascade. */
  boolean deleteById(UUID workspaceId, UUID id);

  /** True when this workspace explicitly removed a built-in provider code from its registry. */
  boolean existsRemoval(UUID workspaceId, String providerCode);

  void recordRemoval(UUID workspaceId, String providerCode, Instant now);

  void clearRemoval(UUID workspaceId, String providerCode);
}
