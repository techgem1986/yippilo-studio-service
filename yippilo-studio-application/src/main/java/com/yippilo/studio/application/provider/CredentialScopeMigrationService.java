package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SecretCipherUnavailableException;
import com.yippilo.studio.domain.provider.ProviderCredential;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * One-time migration of provider credential ciphertext from the legacy workspace-bound AAD ({@code
 * aadScopeId|providerId}) to the platform AAD ({@code platform|providerId}) introduced with V020.
 * Idempotent: rows whose {@code aadScopeId} is already null are skipped, and a row that cannot be
 * decrypted is left untouched (reported, never overwritten) so no secret is lost.
 */
public final class CredentialScopeMigrationService {

  /** Outcome of one migration pass. */
  public record MigrationResult(int migrated, int skipped, int failed) {}

  private final CredentialRepository credentialRepository;
  private final SecretCipher secretCipher;
  private final Clock clock;

  public CredentialScopeMigrationService(
      CredentialRepository credentialRepository, SecretCipher secretCipher, Clock clock) {
    this.credentialRepository = credentialRepository;
    this.secretCipher = secretCipher;
    this.clock = clock;
  }

  public MigrationResult migrateLegacyScopes() {
    List<ProviderCredential> credentials = credentialRepository.listAll();
    int migrated = 0;
    int skipped = 0;
    int failed = 0;
    Instant now = clock.instant();
    for (ProviderCredential credential : credentials) {
      if (credential.aadScopeId() == null) {
        skipped++;
        continue;
      }
      try {
        String legacyAad = CredentialAad.forCredential(credential, credential.providerId());
        String plaintext =
            secretCipher.decrypt(
                credential.encryptedSecret(), credential.encryptionKeyVersion(), legacyAad);
        SecretCipher.EncryptedSecret reencrypted =
            secretCipher.encrypt(plaintext, CredentialAad.platform(credential.providerId()));
        boolean updated =
            credentialRepository.migrateAadScope(
                credential.id(), reencrypted.ciphertext(), reencrypted.keyVersion(), now);
        if (updated) {
          migrated++;
        } else {
          skipped++;
        }
      } catch (SecretCipherUnavailableException exception) {
        // No key material configured: stop, nothing can be re-encrypted.
        failed += credentials.size() - migrated - skipped;
        break;
      } catch (RuntimeException exception) {
        // Leave the row untouched: a failed decrypt must never destroy a stored secret.
        failed++;
      }
    }
    return new MigrationResult(migrated, skipped, failed);
  }
}
