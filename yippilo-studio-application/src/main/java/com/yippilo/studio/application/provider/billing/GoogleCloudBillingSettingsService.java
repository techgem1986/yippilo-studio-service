package com.yippilo.studio.application.provider.billing;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.provider.billing.port.GoogleCloudBillingRepository;
import com.yippilo.studio.application.provider.billing.port.GoogleCloudBillingRepository.Stored;
import com.yippilo.studio.application.provider.billing.port.ServiceAccountInspector;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Platform-wide Google Cloud billing access (service account key + BigQuery billing export table)
 * used for Gemini and Cloud Vision billing reports. The key is encrypted at rest and never returned.
 */
public final class GoogleCloudBillingSettingsService {

  private static final String AAD = "google-cloud-billing";
  private static final int MAX_KEY_LENGTH = 16_384;
  private static final Pattern EXPORT_TABLE =
      Pattern.compile("[a-z][a-z0-9-]{4,28}[a-z0-9]\\.[A-Za-z0-9_]{1,1024}\\.[A-Za-z0-9_]{1,1024}");

  /** Masked view of the setting. */
  public record View(
      boolean configured,
      String clientEmail,
      String projectId,
      String exportTable,
      Instant updatedAt) {}

  private final GoogleCloudBillingRepository repository;
  private final ServiceAccountInspector inspector;
  private final SecretCipher secretCipher;
  private final AdminGuard adminGuard;
  private final AuditPort auditPort;
  private final Clock clock;

  public GoogleCloudBillingSettingsService(
      GoogleCloudBillingRepository repository,
      ServiceAccountInspector inspector,
      SecretCipher secretCipher,
      AdminGuard adminGuard,
      AuditPort auditPort,
      Clock clock) {
    this.repository = repository;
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
        .map(GoogleCloudBillingSettingsService::view)
        .orElseGet(() -> new View(false, null, null, null, null));
  }

  /** Saves the setting; a blank key keeps the stored one. */
  public View save(
      UUID actorUserId, UUID userId, String serviceAccountJson, String exportTable) {
    adminGuard.requireAdmin(actorUserId);
    String table = exportTable == null ? "" : exportTable.strip();
    if (!EXPORT_TABLE.matcher(table).matches()) {
      throw invalid("Billing export table must look like project-id.dataset.table.");
    }
    String key = serviceAccountJson == null ? "" : serviceAccountJson.strip();
    Stored setting;
    if (key.isEmpty()) {
      Stored existing =
          repository
              .find()
              .orElseThrow(() -> invalid("A service account key (JSON) is required."));
      setting =
          new Stored(
              existing.encryptedServiceAccount(),
              existing.keyVersion(),
              existing.clientEmail(),
              existing.projectId(),
              table,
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
      SecretCipher.EncryptedSecret encrypted = secretCipher.encrypt(key, AAD);
      setting =
          new Stored(
              encrypted.ciphertext(),
              encrypted.keyVersion(),
              identity.clientEmail(),
              identity.projectId(),
              table,
              actorUserId,
              clock.instant());
    }
    repository.upsert(setting);
    audit(userId, actorUserId, "GOOGLE_CLOUD_BILLING_CONFIGURED", Map.of("exportTable", table));
    return view(setting);
  }

  public void clear(UUID actorUserId, UUID userId) {
    adminGuard.requireAdmin(actorUserId);
    repository.delete();
    audit(userId, actorUserId, "GOOGLE_CLOUD_BILLING_REMOVED", Map.of());
  }

  /** Decrypted access for billing reports; empty when not configured. */
  public Optional<GoogleCloudBillingCredentials> credentials() {
    return repository
        .find()
        .map(stored ->
            new GoogleCloudBillingCredentials(
                secretCipher.decrypt(stored.encryptedServiceAccount(), stored.keyVersion(), AAD),
                stored.exportTable()));
  }

  private void audit(UUID userId, UUID actorUserId, String action, Map<String, Object> details) {
    auditPort.record(
        new AuditEntry(
            userId, actorUserId, action, "google_cloud_billing", "platform", details));
  }

  private static View view(Stored stored) {
    return new View(
        true, stored.clientEmail(), stored.projectId(), stored.exportTable(), stored.updatedAt());
  }

  private static ApplicationException invalid(String message) {
    return ApplicationException.validation("INVALID_GOOGLE_CLOUD_BILLING", message);
  }
}
