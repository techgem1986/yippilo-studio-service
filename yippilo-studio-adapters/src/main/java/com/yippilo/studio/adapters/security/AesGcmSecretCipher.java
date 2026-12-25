package com.yippilo.studio.adapters.security;

import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SecretCipherUnavailableException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM credential encryption with versioned master keys (FR-AI-003, SRS §10.1).
 *
 * <p>Key material comes from {@code yippilo.security.encryption-key}: either a single base64
 * 32-byte key or comma-separated {@code keyId:base64Key} entries. Ciphertext layout is {@code
 * IV(12) || ciphertext || tag(16)}; the associated data binds it to the workspace/provider pair.
 */
@Component
public class AesGcmSecretCipher implements SecretCipher {

  private static final String TRANSFORMATION = "AES/GCM/NoPadding";
  private static final int IV_LENGTH = 12;
  private static final int TAG_BITS = 128;
  private static final int KEY_LENGTH_BYTES = 32;

  private final Map<String, SecretKey> keys;
  private final String activeKeyVersion;
  private final SecureRandom random = new SecureRandom();

  public AesGcmSecretCipher(
      @Value("${yippilo.security.encryption-key:}") String keyMaterial,
      @Value("${yippilo.security.encryption-key-version:k1}") String activeKeyVersion) {
    String version =
        activeKeyVersion == null || activeKeyVersion.isBlank() ? "k1" : activeKeyVersion.trim();
    this.activeKeyVersion = version;
    this.keys = parseKeys(keyMaterial, version);
    if (!keys.isEmpty() && !keys.containsKey(version)) {
      throw new IllegalStateException(
          "Active encryption key version '" + version + "' is not present in APP_ENCRYPTION_KEY");
    }
  }

  @Override
  public String activeKeyVersion() {
    ensureConfigured();
    return activeKeyVersion;
  }

  @Override
  public EncryptedSecret encrypt(String plaintext, String associatedData) {
    ensureConfigured();
    if (plaintext == null || plaintext.isEmpty()) {
      throw new IllegalArgumentException("plaintext must not be empty");
    }
    SecretKey key = keys.get(activeKeyVersion);
    try {
      byte[] iv = new byte[IV_LENGTH];
      random.nextBytes(iv);
      Cipher cipher = Cipher.getInstance(TRANSFORMATION);
      cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
      if (associatedData != null) {
        cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
      }
      byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
      byte[] envelope = new byte[IV_LENGTH + encrypted.length];
      System.arraycopy(iv, 0, envelope, 0, IV_LENGTH);
      System.arraycopy(encrypted, 0, envelope, IV_LENGTH, encrypted.length);
      return new EncryptedSecret(envelope, activeKeyVersion);
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("AES-GCM encryption failed", exception);
    }
  }

  @Override
  public String decrypt(byte[] ciphertext, String keyVersion, String associatedData) {
    ensureConfigured();
    if (ciphertext == null || ciphertext.length <= IV_LENGTH) {
      throw new IllegalArgumentException("ciphertext is malformed");
    }
    SecretKey key = keys.get(keyVersion == null ? "" : keyVersion.trim());
    if (key == null) {
      throw new IllegalStateException("Unknown encryption key version: " + keyVersion);
    }
    try {
      byte[] iv = new byte[IV_LENGTH];
      System.arraycopy(ciphertext, 0, iv, 0, IV_LENGTH);
      Cipher cipher = Cipher.getInstance(TRANSFORMATION);
      cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
      if (associatedData != null) {
        cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
      }
      byte[] plaintext = cipher.doFinal(ciphertext, IV_LENGTH, ciphertext.length - IV_LENGTH);
      return new String(plaintext, StandardCharsets.UTF_8);
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("AES-GCM decryption failed", exception);
    }
  }

  private void ensureConfigured() {
    if (keys.isEmpty()) {
      throw new SecretCipherUnavailableException(
          "ENCRYPTION_KEY_NOT_CONFIGURED",
          "APP_ENCRYPTION_KEY is not configured; provider credentials cannot be encrypted or decrypted.");
    }
  }

  static Map<String, SecretKey> parseKeys(String keyMaterial, String defaultKeyId) {
    Map<String, SecretKey> parsed = new LinkedHashMap<>();
    if (keyMaterial == null || keyMaterial.isBlank()) {
      return parsed;
    }
    for (String entry : keyMaterial.split(",")) {
      String trimmed = entry.trim();
      if (trimmed.isEmpty()) {
        continue;
      }
      String keyId = defaultKeyId;
      String encoded = trimmed;
      int separator = trimmed.indexOf(':');
      if (separator > 0) {
        keyId = trimmed.substring(0, separator).trim();
        encoded = trimmed.substring(separator + 1).trim();
      }
      if (keyId.isEmpty() || encoded.isEmpty()) {
        throw new IllegalStateException("Malformed encryption key entry");
      }
      byte[] decoded;
      try {
        decoded = Base64.getDecoder().decode(encoded);
      } catch (IllegalArgumentException exception) {
        throw new IllegalStateException(
            "Encryption key '" + keyId + "' is not valid base64", exception);
      }
      if (decoded.length != KEY_LENGTH_BYTES) {
        throw new IllegalStateException(
            "Encryption key '" + keyId + "' must decode to 32 bytes (AES-256)");
      }
      parsed.put(keyId, new SecretKeySpec(decoded, "AES"));
    }
    return parsed;
  }
}
