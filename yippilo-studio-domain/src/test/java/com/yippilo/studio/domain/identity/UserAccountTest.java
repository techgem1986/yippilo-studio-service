package com.yippilo.studio.domain.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserAccountTest {

  private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

  private UserAccount account() {
    return UserAccount.create(
        UUID.randomUUID(),
        "Admin@Yippilo.Local ",
        "hash",
        "Local Admin",
        UserRole.ADMIN,
        true,
        NOW);
  }

  @Test
  void normalizesEmailAndRejectsInvalidValues() {
    assertThat(account().email()).isEqualTo("admin@yippilo.local");
    assertThatThrownBy(() ->
            new UserAccount(
                UUID.randomUUID(),
                "not-an-email",
                "h",
                "Name",
                UserRole.MEMBER,
                UserStatus.ACTIVE,
                false,
                Map.of(),
                0,
                null,
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void locksAfterMaxFailedAttemptsAndUnlocksOnSuccess() {
    UserAccount once = account().registerFailedLogin(NOW, 3, Duration.ofMinutes(15));
    assertThat(once.failedLoginAttempts()).isEqualTo(1);
    assertThat(once.isLocked(NOW)).isFalse();

    UserAccount locked =
        once.registerFailedLogin(NOW, 3, Duration.ofMinutes(15))
            .registerFailedLogin(NOW, 3, Duration.ofMinutes(15));
    assertThat(locked.failedLoginAttempts()).isEqualTo(3);
    assertThat(locked.isLocked(NOW)).isTrue();
    assertThat(locked.isLocked(NOW.plus(Duration.ofMinutes(16)))).isFalse();

    UserAccount reset = locked.registerSuccessfulLogin(NOW);
    assertThat(reset.failedLoginAttempts()).isZero();
    assertThat(reset.lockedUntil()).isNull();
  }

  @Test
  void preferencesAreDefensivelyCopied() {
    var preferences = new java.util.HashMap<String, Object>();
    preferences.put("theme", "dark");
    UserAccount user = account().withPreferences(preferences, NOW);
    preferences.put("theme", "light");

    assertThat(user.preferences()).containsEntry("theme", "dark");
  }
}
