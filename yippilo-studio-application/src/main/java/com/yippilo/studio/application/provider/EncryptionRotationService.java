package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SecretCipherUnavailableException;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.provider.KeyRotationResult;
import com.yippilo.studio.domain.provider.ProviderCredential;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Transactional credential re-encryption under the active master key version (FR-AI-003, SRS §10.1
 * token rotation). Each credential is updated with an optimistic key-version guard so a concurrent
 * change aborts the rotation instead of overwriting it.
 */
public final class EncryptionRotationService {

  private final WorkspaceService workspaceService;
  private final CredentialRepository credentialRepository;
  private final SecretCipher secretCipher;
  private final TransactionRunner transactions;
  private final AuditPort auditPort;
  private final Clock clock;

  public EncryptionRotationService(
      WorkspaceService workspaceService,
      CredentialRepository credentialRepository,
      SecretCipher secretCipher,
      TransactionRunner transactions,
      AuditPort auditPort,
      Clock clock) {
    this.workspaceService = workspaceService;
    this.credentialRepository = credentialRepository;
    this.secretCipher = secretCipher;
    this.transactions = transactions;
    this.auditPort = auditPort;
    this.clock = clock;
  }

  public KeyRotationResult rotate(UUID actorUserId, UUID workspaceId) {
    WorkspaceAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    String activeKeyVersion;
    try {
      activeKeyVersion = secretCipher.activeKeyVersion();
    } catch (SecretCipherUnavailableException exception) {
      throw ApplicationException.conflict(
          "ENCRYPTION_KEY_NOT_CONFIGURED",
          "Configure APP_ENCRYPTION_KEY (and APP_ENCRYPTION_KEY_VERSION) before rotating keys.");
    }
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      List<ProviderCredential> credentials = credentialRepository.listByWorkspace(workspaceId);
      List<String> previousVersions = new ArrayList<>();
      int reencrypted = 0;
      for (ProviderCredential credential : credentials) {
        if (credential.encryptionKeyVersion().equals(activeKeyVersion)) {
          continue;
        }
        String associatedData = credential.workspaceId() + "|" + credential.providerId();
        SecretCipher.EncryptedSecret newSecret;
        try {
          newSecret =
              secretCipher.reencrypt(
                  credential.encryptedSecret(), credential.encryptionKeyVersion(), associatedData);
        } catch (SecretCipherUnavailableException exception) {
          throw ApplicationException.conflict(
              "ENCRYPTION_KEY_NOT_CONFIGURED",
              "Configure APP_ENCRYPTION_KEY (and APP_ENCRYPTION_KEY_VERSION) before rotating keys.");
        } catch (RuntimeException exception) {
          throw new ApplicationException(
              "CREDENTIAL_DECRYPTION_FAILED",
              ErrorCategory.INTERNAL,
              "Stored credential could not be decrypted during rotation.",
              exception);
        }
        boolean updated =
            credentialRepository.updateSecret(
                credential.id(),
                credential.encryptionKeyVersion(),
                newSecret.ciphertext(),
                newSecret.keyVersion(),
                now);
        if (!updated) {
          throw ApplicationException.conflict(
              "KEY_ROTATION_CONFLICT", "A credential changed during rotation. Retry the rotation.");
        }
        previousVersions.add(credential.encryptionKeyVersion());
        reencrypted++;
      }
      String previousKeyVersion = dominant(previousVersions);
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "ENCRYPTION_KEY_ROTATED",
              "workspace",
              workspaceId.toString(),
              detail(previousKeyVersion, activeKeyVersion, reencrypted)));
      return new KeyRotationResult(previousKeyVersion, activeKeyVersion, reencrypted);
    });
  }

  private static String dominant(List<String> versions) {
    if (versions.isEmpty()) {
      return null;
    }
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (String version : versions) {
      counts.merge(version, 1, Integer::sum);
    }
    return counts.entrySet().stream()
        .max(
            Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue)
                .thenComparing(Map.Entry::getKey))
        .map(Map.Entry::getKey)
        .orElse(null);
  }

  private static Map<String, Object> detail(
      String previousKeyVersion, String activeKeyVersion, int reencrypted) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("previousKeyVersion", previousKeyVersion == null ? "" : previousKeyVersion);
    detail.put("activeKeyVersion", activeKeyVersion);
    detail.put("reencryptedCredentials", reencrypted);
    return detail;
  }
}
