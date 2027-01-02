package com.yippilo.studio.application.social.port;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Persistence for the single platform-wide Firebase Storage setting. */
public interface FirebaseStorageRepository {

  record Stored(
      byte[] encryptedServiceAccount,
      String keyVersion,
      String clientEmail,
      String projectId,
      String bucket,
      UUID updatedBy,
      Instant updatedAt) {}

  Optional<Stored> find();

  void upsert(Stored setting);

  void delete();
}
