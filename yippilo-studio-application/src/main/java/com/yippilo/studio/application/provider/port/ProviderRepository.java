package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.Provider;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Platform-wide provider registry (persona 2). Providers, their health snapshots and the models
 * discovered for them are shared by every account and configured by platform administrators.
 */
public interface ProviderRepository {

  List<Provider> findAll();

  Optional<Provider> findById(UUID id);

  Optional<Provider> findByCode(String providerCode);

  boolean existsByCode(String providerCode);

  void insert(Provider provider);

  void update(Provider provider);

  boolean deleteById(UUID id);
}
