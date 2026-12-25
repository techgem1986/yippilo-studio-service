package com.yippilo.studio.application.provider.port;

/**
 * Encrypts provider secrets at rest with AES-256-GCM and versioned master keys (FR-AI-003, SRS
 * §10.1). The associated data binds ciphertext to its workspace/provider so a stolen ciphertext
 * cannot be moved between records. Implementations fail with {@link
 * SecretCipherUnavailableException} when no key material is configured.
 */
public interface SecretCipher {

  /** Ciphertext plus the key version it was encrypted under. */
  record EncryptedSecret(byte[] ciphertext, String keyVersion) {}

  String activeKeyVersion();

  EncryptedSecret encrypt(String plaintext, String associatedData);

  String decrypt(byte[] ciphertext, String keyVersion, String associatedData);

  /** Re-encrypts an existing ciphertext under the active key version. */
  default EncryptedSecret reencrypt(byte[] ciphertext, String keyVersion, String associatedData) {
    String plaintext = decrypt(ciphertext, keyVersion, associatedData);
    return encrypt(plaintext, associatedData);
  }
}
