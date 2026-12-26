package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.Provider;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProviderRepository {

  List<Provider> findAll();

  List<Provider> findAllForWorkspace(UUID workspaceId);

  Optional<Provider> findById(UUID id);

  Optional<Provider> findByCode(String providerCode);

  boolean existsByCode(String providerCode);

  void insert(Provider provider);

  void update(Provider provider);

  /** Deletes the provider row; credentials and discovered models cascade in the database. */
  boolean deleteById(UUID id);

  /** True when a user explicitly removed this provider code from the seeded catalog. */
  boolean existsRemoval(UUID workspaceId, String providerCode);

  void recordRemoval(UUID workspaceId, String providerCode, Instant now);

  void clearRemoval(UUID workspaceId, String providerCode);
}
