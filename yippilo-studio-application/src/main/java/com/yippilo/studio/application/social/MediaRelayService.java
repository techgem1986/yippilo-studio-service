package com.yippilo.studio.application.social;

import com.yippilo.studio.application.provider.port.SecretCipher;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Signed, expiring public links for rendered videos (HOSTED_RELAY media delivery, SRS §3.2).
 *
 * <p>Platforms that download the video themselves (Instagram {@code video_url}, Facebook {@code
 * file_url}) need a publicly reachable URL. Rather than exposing the object store, the studio can
 * serve the object itself under {@code /api/v1/public/media/<token>}: the token is an AES-GCM
 * ciphertext (via {@link SecretCipher}) of {@code objectKey + expiry}, so it is tamper-evident,
 * carries no storage credentials and stops working when it expires. A rotated master key simply
 * invalidates outstanding links — publishing requests a fresh one every time.
 */
public final class MediaRelayService {

  /** Path the public relay endpoint is served under (absolute path on the API). */
  public static final String PATH_PREFIX = "/api/v1/public/media/";

  private static final String ASSOCIATED_DATA = "yippilo.media.relay";

  private final SecretCipher cipher;
  private final Clock clock;

  public MediaRelayService(SecretCipher cipher, Clock clock) {
    this.cipher = cipher;
    this.clock = clock;
  }

  /** Issues the signed token granting read access to {@code objectKey} for {@code ttl}. */
  public String token(String objectKey, Duration ttl) {
    if (objectKey == null || objectKey.isBlank()) {
      throw new IllegalArgumentException("objectKey is required");
    }
    Duration effectiveTtl =
        ttl == null || ttl.isZero() || ttl.isNegative() ? Duration.ofMinutes(5) : ttl;
    long expiresAt = clock.instant().plus(effectiveTtl).getEpochSecond();
    SecretCipher.EncryptedSecret secret =
        cipher.encrypt(objectKey + "\n" + expiresAt, ASSOCIATED_DATA);
    return secret.keyVersion()
        + "."
        + Base64.getUrlEncoder().withoutPadding().encodeToString(secret.ciphertext());
  }

  /** Public path (relative to the API origin) that serves {@code objectKey} for {@code ttl}. */
  public String signedPath(String objectKey, Duration ttl) {
    return PATH_PREFIX + token(objectKey, ttl);
  }

  /**
   * Resolves a relay token to its object key. Empty when the token is malformed, tampered with,
   * signed under an unknown key or expired.
   */
  public Optional<String> objectKey(String token) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    int separator = token.indexOf('.');
    if (separator <= 0 || separator == token.length() - 1) {
      return Optional.empty();
    }
    String keyVersion = token.substring(0, separator);
    byte[] ciphertext;
    try {
      ciphertext = Base64.getUrlDecoder().decode(token.substring(separator + 1));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
    String payload;
    try {
      payload = cipher.decrypt(ciphertext, keyVersion, ASSOCIATED_DATA);
    } catch (RuntimeException exception) {
      // Wrong key version, tampered ciphertext or unavailable key: never a valid grant.
      return Optional.empty();
    }
    int newline = payload.lastIndexOf('\n');
    if (newline <= 0) {
      return Optional.empty();
    }
    String objectKey = payload.substring(0, newline);
    long expiresAt;
    try {
      expiresAt = Long.parseLong(payload.substring(newline + 1).trim());
    } catch (NumberFormatException exception) {
      return Optional.empty();
    }
    if (clock.instant().isAfter(Instant.ofEpochSecond(expiresAt))) {
      return Optional.empty();
    }
    return Optional.of(objectKey);
  }

  /** True when a relay token resolves (signature and expiry are valid). */
  public boolean valid(String token) {
    return objectKey(token).isPresent();
  }
}
