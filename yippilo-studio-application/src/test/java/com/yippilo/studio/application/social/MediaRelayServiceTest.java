package com.yippilo.studio.application.social;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.provider.port.SecretCipher;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/**
 * HOSTED_RELAY grants: a relay token is a tamper-evident, expiring grant for exactly one object key
 * — no session, no storage credentials, and it stops working when it expires or is edited.
 */
class MediaRelayServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
  private static final String OBJECT_KEY = "users/ws/videos/p/renders/r/output.mp4";

  /** Minimal reversible stand-in for the AES-GCM cipher; the AAD prefix stays bound. */
  private static final class FakeCipher implements SecretCipher {
    @Override
    public String activeKeyVersion() {
      return "k1";
    }

    @Override
    public EncryptedSecret encrypt(String plaintext, String associatedData) {
      String bound = associatedData + "|" + plaintext;
      return new EncryptedSecret(
          Base64.getEncoder().encode(bound.getBytes(StandardCharsets.UTF_8)), "k1");
    }

    @Override
    public String decrypt(byte[] ciphertext, String keyVersion, String associatedData) {
      if (!"k1".equals(keyVersion)) {
        throw new IllegalStateException("Unknown encryption key version");
      }
      String value = new String(Base64.getDecoder().decode(ciphertext), StandardCharsets.UTF_8);
      String prefix = associatedData + "|";
      if (!value.startsWith(prefix)) {
        throw new IllegalArgumentException("AAD mismatch");
      }
      return value.substring(prefix.length());
    }
  }

  private static MediaRelayService at(Instant instant) {
    return new MediaRelayService(new FakeCipher(), Clock.fixed(instant, ZoneOffset.UTC));
  }

  @Test
  void issuesAPathThatResolvesBackToTheObjectKey() {
    MediaRelayService service = at(NOW);

    String path = service.signedPath(OBJECT_KEY, Duration.ofMinutes(15));
    String token = path.substring(MediaRelayService.PATH_PREFIX.length());

    assertThat(path).startsWith("/api/v1/public/media/");
    assertThat(service.objectKey(token)).contains(OBJECT_KEY);
  }

  @Test
  void rejectsAnExpiredGrant() {
    String token = at(NOW).token(OBJECT_KEY, Duration.ofMinutes(15));

    assertThat(at(NOW.plus(Duration.ofMinutes(14))).objectKey(token)).contains(OBJECT_KEY);
    assertThat(at(NOW.plus(Duration.ofMinutes(16))).objectKey(token)).isEmpty();
  }

  @Test
  void rejectsATamperedToken() {
    MediaRelayService service = at(NOW);
    String token = service.token(OBJECT_KEY, Duration.ofMinutes(15));
    String tampered = token.substring(0, token.length() - 2) + "zz";

    assertThat(service.objectKey(tampered)).isEmpty();
    assertThat(service.objectKey("not-a-token")).isEmpty();
    assertThat(service.objectKey("")).isEmpty();
    assertThat(service.objectKey(null)).isEmpty();
  }

  @Test
  void rejectsATokenSignedUnderAnotherKeyVersion() {
    MediaRelayService service = at(NOW);
    String token = service.token(OBJECT_KEY, Duration.ofMinutes(15));

    assertThat(service.objectKey("k9" + token.substring(token.indexOf('.')))).isEmpty();
  }
}
