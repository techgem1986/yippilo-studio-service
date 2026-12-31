package com.yippilo.studio.application.social;

import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.domain.social.SocialAccount;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One-time migration of social OAuth token ciphertext from the legacy workspace-bound AAD ({@code
 * social:{workspaceId}|accountId}, kept in {@code aadScopeId}) to the account scope ({@code
 * social:{userId}|accountId}) introduced with V020. Idempotent: accounts without a legacy scope are
 * never selected, and a row that cannot be decrypted is left untouched (reported, never
 * overwritten) so no stored token is lost.
 */
public final class SocialTokenScopeMigrationService {

  /** Outcome of one migration pass. */
  public record MigrationResult(int migrated, int skipped, int failed) {}

  private final SocialAccountRepository accountRepository;
  private final SocialTokenCipher tokenCipher;
  private final Clock clock;

  public SocialTokenScopeMigrationService(
      SocialAccountRepository accountRepository, SocialTokenCipher tokenCipher, Clock clock) {
    this.accountRepository = accountRepository;
    this.tokenCipher = tokenCipher;
    this.clock = clock;
  }

  public MigrationResult migrateLegacyScopes() {
    List<SocialAccount> accounts = accountRepository.listWithLegacyScope();
    int migrated = 0;
    int skipped = 0;
    int failed = 0;
    Instant now = clock.instant();
    for (SocialAccount account : accounts) {
      try {
        UUID legacyScope = account.tokenScopeId();
        String accessPlaintext =
            tokenCipher.decrypt(
                legacyScope,
                account.id(),
                account.encryptedAccessToken(),
                account.tokenKeyVersion());
        SocialTokenCipher.EncryptedSecret access =
            tokenCipher.encrypt(account.userId(), account.id(), accessPlaintext);
        SocialTokenCipher.EncryptedSecret refresh = null;
        if (account.encryptedRefreshToken() != null) {
          String refreshPlaintext =
              tokenCipher.decrypt(
                  legacyScope,
                  account.id(),
                  account.encryptedRefreshToken(),
                  account.tokenKeyVersion());
          refresh = tokenCipher.encrypt(account.userId(), account.id(), refreshPlaintext);
        }
        boolean updated =
            accountRepository.migrateTokenScope(
                account.id(),
                access.ciphertext(),
                refresh == null ? null : refresh.ciphertext(),
                access.keyVersion(),
                now);
        if (updated) {
          migrated++;
        } else {
          skipped++;
        }
      } catch (RuntimeException exception) {
        // Leave the row untouched: a failed decrypt must never destroy a stored token.
        failed++;
      }
    }
    return new MigrationResult(migrated, skipped, failed);
  }
}
