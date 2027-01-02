package com.yippilo.studio.application.social;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.provider.billing.port.ServiceAccountInspector;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.social.port.FirebaseStorageRepository;
import com.yippilo.studio.application.social.port.FirebaseStorageRepository.Stored;
import com.yippilo.studio.application.social.port.StagingBucketPort;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Platform-wide Firebase Storage access (service account key + bucket) used to stage videos for
 * Instagram and Facebook. The key is encrypted at rest and never returned.
 */
public final class FirebaseStorageSettingsService {

  private static final String AAD = "firebase-storage";
  private static final int MAX_KEY_LENGTH = 16_384;
  private static final Pattern BUCKET = Pattern.compile("[a-z0-9][a-z0-9._-]{1,220}[a-z0-9]");

  /** Masked view of the setting. */
  public record View(
      boolean configured,
      String clientEmail,
      String projectId,
      String bucket,
      Instant updatedAt) {}

  private final FirebaseStorageRepository repository;
  private final StagingBucketPort stagingBucket;
  private final ServiceAccountInspector inspector;
  private final SecretCipher secretCipher;
  private final AdminGuard adminGuard;
  private final AuditPort auditPort;
  private final Clock clock;

  public FirebaseStorageSettingsService(
      FirebaseStorageRepository repository,
      StagingBucketPort stagingBucket,
      ServiceAccountInspector inspector,
      SecretCipher secretCipher,
      AdminGuard adminGuard,
      AuditPort auditPort,
      Clock clock) {
    this.repository = repository;
    this.stagingBucket = stagingBucket;
    this.inspector = inspector;
    this.secretCipher = secretCipher;
    this.adminGuard = adminGuard;
    this.auditPort = auditPort;
    this.clock = clock;
  }

  public View get(UUID actorUserId) {
    adminGuard.requireAdmin(actorUserId);
    return repository
        .find()
        .map(FirebaseStorageSettingsService::view)
        .orElseGet(() -> new View(false, null, null, null, null));
  }

  /** Saves the setting after proving the bucket is writable; a blank key keeps the stored one. */
  public View save(UUID actorUserId, UUID userId, String serviceAccountJson, String bucketName) {
    adminGuard.requireAdmin(actorUserId);
    String bucket = bucketName == null ? "" : bucketName.strip();
    bucket = bucket.replaceFirst("^gs://", "").replaceFirst("/+$", "");
    if (!BUCKET.matcher(bucket).matches()) {
      throw invalid("Enter the bucket name, for example my-project.firebasestorage.app.");
    }
    String key = serviceAccountJson == null ? "" : serviceAccountJson.strip();
    Stored setting;
    if (key.isEmpty()) {
      Stored existing =
          repository
              .find()
              .orElseThrow(() -> invalid("A service account key (JSON) is required."));
      verify(new StagingBucketPort.Access(decrypt(existing), bucket));
      setting =
          new Stored(
              existing.encryptedServiceAccount(),
              existing.keyVersion(),
              existing.clientEmail(),
              existing.projectId(),
              bucket,
              actorUserId,
              clock.instant());
    } else {
      if (key.length() > MAX_KEY_LENGTH) {
        throw invalid("The service account key is too large.");
      }
      ServiceAccountInspector.Identity identity;
      try {
        identity = inspector.inspect(key);
      } catch (IllegalArgumentException exception) {
        throw invalid(exception.getMessage());
      }
      verify(new StagingBucketPort.Access(key, bucket));
      SecretCipher.EncryptedSecret encrypted = secretCipher.encrypt(key, AAD);
      setting =
          new Stored(
              encrypted.ciphertext(),
              encrypted.keyVersion(),
              identity.clientEmail(),
              identity.projectId(),
              bucket,
              actorUserId,
              clock.instant());
    }
    repository.upsert(setting);
    audit(userId, actorUserId, "FIREBASE_STORAGE_CONFIGURED", Map.of("bucket", bucket));
    return view(setting);
  }

  public void clear(UUID actorUserId, UUID userId) {
    adminGuard.requireAdmin(actorUserId);
    repository.delete();
    audit(userId, actorUserId, "FIREBASE_STORAGE_REMOVED", Map.of());
  }

  /** Decrypted access for publishing; empty when not configured. */
  public Optional<StagingBucketPort.Access> access() {
    return repository
        .find()
        .map(stored -> new StagingBucketPort.Access(decrypt(stored), stored.bucket()));
  }

  private void verify(StagingBucketPort.Access access) {
    String probe = "publish-staging/access-check-" + UUID.randomUUID();
    try {
      stagingBucket.upload(
          access,
          probe,
          new ByteArrayInputStream("ok".getBytes(StandardCharsets.UTF_8)),
          "text/plain");
      stagingBucket.delete(access, probe);
    } catch (IOException | RuntimeException exception) {
      throw invalid(
          "Could not write to and delete from the bucket. Check the bucket name and that the"
              + " service account has the Storage Object Admin role on it.");
    }
  }

  private String decrypt(Stored stored) {
    return secretCipher.decrypt(stored.encryptedServiceAccount(), stored.keyVersion(), AAD);
  }

  private void audit(UUID userId, UUID actorUserId, String action, Map<String, Object> details) {
    auditPort.record(
        new AuditEntry(userId, actorUserId, action, "firebase_storage", "platform", details));
  }

  private static View view(Stored stored) {
    return new View(
        true, stored.clientEmail(), stored.projectId(), stored.bucket(), stored.updatedAt());
  }

  private static ApplicationException invalid(String message) {
    return ApplicationException.validation("INVALID_FIREBASE_STORAGE", message);
  }
}
