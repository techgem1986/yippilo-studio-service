package com.yippilo.studio.application.provider.billing.port;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Persistence for the single platform-wide Google Cloud billing setting. */
public interface GoogleCloudBillingRepository {

  record Stored(
      byte[] encryptedServiceAccount,
      String keyVersion,
      String clientEmail,
      String projectId,
      String exportTable,
      UUID updatedBy,
      Instant updatedAt) {}

  Optional<Stored> find();

  void upsert(Stored setting);

  void delete();
}
