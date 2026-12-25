package com.yippilo.studio.adapters.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SecretCipherUnavailableException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class AesGcmSecretCipherTest {

  private static final String KEY_V1 =
      Base64.getEncoder()
          .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
  private static final String KEY_V2 =
      Base64.getEncoder()
          .encodeToString("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8));

  @Test
  void encryptsAndDecryptsWithBoundAssociatedData() {
    AesGcmSecretCipher cipher = new AesGcmSecretCipher("k1:" + KEY_V1, "k1");
    SecretCipher.EncryptedSecret secret = cipher.encrypt("sk-live-secret-key", "ws|provider");
    assertThat(secret.keyVersion()).isEqualTo("k1");
    assertThat(new String(secret.ciphertext(), StandardCharsets.ISO_8859_1))
        .doesNotContain("sk-live-secret-key");
    assertThat(cipher.decrypt(secret.ciphertext(), "k1", "ws|provider"))
        .isEqualTo("sk-live-secret-key");
    assertThatThrownBy(() -> cipher.decrypt(secret.ciphertext(), "k1", "other|provider"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void usesRandomIvForEachEncryption() {
    AesGcmSecretCipher cipher = new AesGcmSecretCipher("k1:" + KEY_V1, "k1");
    SecretCipher.EncryptedSecret first = cipher.encrypt("same-secret", "ws|provider");
    SecretCipher.EncryptedSecret second = cipher.encrypt("same-secret", "ws|provider");
    assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext());
  }

  @Test
  void reencryptsUnderRotatedActiveKeyVersion() {
    AesGcmSecretCipher cipher = new AesGcmSecretCipher("k1:" + KEY_V1 + ",k2:" + KEY_V2, "k2");
    SecretCipher.EncryptedSecret old = cipher.encrypt("sk-live-secret-key", "ws|provider");
    // Simulate a ciphertext written under k1 while k2 is not yet active.
    AesGcmSecretCipher v1Cipher = new AesGcmSecretCipher("k1:" + KEY_V1, "k1");
    SecretCipher.EncryptedSecret legacy = v1Cipher.encrypt("sk-live-secret-key", "ws|provider");
    SecretCipher.EncryptedSecret rotated =
        cipher.reencrypt(legacy.ciphertext(), "k1", "ws|provider");
    assertThat(rotated.keyVersion()).isEqualTo("k2");
    assertThat(cipher.activeKeyVersion()).isEqualTo("k2");
    assertThat(cipher.decrypt(rotated.ciphertext(), "k2", "ws|provider"))
        .isEqualTo("sk-live-secret-key");
    assertThat(old.keyVersion()).isNotNull();
  }

  @Test
  void failsExplicitlyWhenKeyMaterialIsMissingOrMalformed() {
    AesGcmSecretCipher unconfigured = new AesGcmSecretCipher("", "k1");
    assertThatThrownBy(() -> unconfigured.encrypt("secret", "ws|provider"))
        .isInstanceOf(SecretCipherUnavailableException.class)
        .extracting(exception -> ((SecretCipherUnavailableException) exception).code())
        .isEqualTo("ENCRYPTION_KEY_NOT_CONFIGURED");
    assertThatThrownBy(() -> new AesGcmSecretCipher("k1:c2hvcnQ=", "k1"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("32 bytes");
  }
}
