package com.yippilo.studio.application.social;

import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SecretCipherUnavailableException;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import java.util.UUID;

/**
 * Encrypts/decrypts social OAuth tokens with the shared AES-256-GCM {@link SecretCipher}
 * (FR-SOC-010, SRS §10). AAD is bound to {@code workspaceId|platform|accountKey} so ciphertext from
 * one account cannot be replayed for another. Tokens are never logged or returned in API responses.
 */
public final class SocialTokenCipher {

  public record EncryptedSecret(byte[] ciphertext, String keyVersion) {}

  private final SecretCipher cipher;

  public SocialTokenCipher(SecretCipher cipher) {
    this.cipher = cipher;
  }

  public EncryptedSecret encrypt(UUID workspaceId, UUID accountId, String token) {
    try {
      SecretCipher.EncryptedSecret encrypted = cipher.encrypt(token, aad(workspaceId, accountId));
      return new EncryptedSecret(encrypted.ciphertext(), encrypted.keyVersion());
    } catch (SecretCipherUnavailableException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new ApplicationException(
          "TOKEN_ENCRYPTION_FAILED",
          ErrorCategory.INTERNAL,
          "The OAuth token could not be encrypted with the configured key material.",
          exception);
    }
  }

  public String decrypt(UUID workspaceId, UUID accountId, byte[] ciphertext, String keyVersion) {
    if (ciphertext == null) {
      return null;
    }
    try {
      return cipher.decrypt(ciphertext, keyVersion, aad(workspaceId, accountId));
    } catch (SecretCipherUnavailableException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new ApplicationException(
          "TOKEN_DECRYPTION_FAILED",
          ErrorCategory.INTERNAL,
          "The stored OAuth token could not be decrypted with the configured key material.",
          exception);
    }
  }

  private static String aad(UUID workspaceId, UUID accountId) {
    return "social:" + workspaceId + "|" + accountId;
  }

  /** Visible for tests: the AAD string a token is bound to. */
  static String aadFor(UUID workspaceId, UUID accountId) {
    return aad(workspaceId, accountId);
  }
}
