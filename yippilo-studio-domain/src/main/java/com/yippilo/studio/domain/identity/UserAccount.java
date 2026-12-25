package com.yippilo.studio.domain.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Identity aggregate. The password hash is retained for authentication adapters but must never be
 * exposed by transport DTOs.
 */
public record UserAccount(
    UUID id,
    String email,
    String passwordHash,
    String displayName,
    UserRole role,
    UserStatus status,
    boolean emailVerified,
    Map<String, Object> preferences,
    int failedLoginAttempts,
    Instant lockedUntil,
    Instant createdAt,
    Instant updatedAt) {

  public UserAccount {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(passwordHash, "passwordHash");
    email = normalizeEmail(email);
    if (email.isEmpty() || !email.contains("@")) {
      throw new IllegalArgumentException("email must be a valid address");
    }
    if (displayName == null || displayName.isBlank()) {
      throw new IllegalArgumentException("displayName must not be blank");
    }
    displayName = displayName.trim();
    Objects.requireNonNull(role, "role");
    Objects.requireNonNull(status, "status");
    preferences = copyPreferences(preferences);
    if (failedLoginAttempts < 0) {
      throw new IllegalArgumentException("failedLoginAttempts must be >= 0");
    }
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public static String normalizeEmail(String email) {
    return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
  }

  public static UserAccount create(
      UUID id,
      String email,
      String passwordHash,
      String displayName,
      UserRole role,
      boolean emailVerified,
      Instant now) {
    return new UserAccount(
        id,
        email,
        passwordHash,
        displayName,
        role,
        UserStatus.ACTIVE,
        emailVerified,
        Map.of(),
        0,
        null,
        now,
        now);
  }

  public boolean isActive() {
    return status == UserStatus.ACTIVE;
  }

  public boolean isLocked(Instant now) {
    return lockedUntil != null && lockedUntil.isAfter(now);
  }

  public boolean canAuthenticate(Instant now) {
    return isActive() && !isLocked(now);
  }

  public UserAccount registerFailedLogin(Instant now, int maxAttempts, Duration lockDuration) {
    int attempts = failedLoginAttempts + 1;
    Instant lock = attempts >= maxAttempts ? now.plus(lockDuration) : null;
    return new UserAccount(
        id,
        email,
        passwordHash,
        displayName,
        role,
        status,
        emailVerified,
        preferences,
        attempts,
        lock,
        createdAt,
        now);
  }

  public UserAccount registerSuccessfulLogin(Instant now) {
    return new UserAccount(
        id,
        email,
        passwordHash,
        displayName,
        role,
        status,
        emailVerified,
        preferences,
        0,
        null,
        createdAt,
        now);
  }

  public UserAccount withPasswordHash(String newPasswordHash, Instant now) {
    return new UserAccount(
        id,
        email,
        newPasswordHash,
        displayName,
        role,
        status,
        emailVerified,
        preferences,
        0,
        null,
        createdAt,
        now);
  }

  public UserAccount withProfile(String newDisplayName, String newEmail, Instant now) {
    return new UserAccount(
        id,
        newEmail,
        passwordHash,
        newDisplayName,
        role,
        status,
        emailVerified,
        preferences,
        failedLoginAttempts,
        lockedUntil,
        createdAt,
        now);
  }

  public UserAccount withPreferences(Map<String, Object> newPreferences, Instant now) {
    return new UserAccount(
        id,
        email,
        passwordHash,
        displayName,
        role,
        status,
        emailVerified,
        newPreferences,
        failedLoginAttempts,
        lockedUntil,
        createdAt,
        now);
  }

  public UserAccount verified(Instant now) {
    return new UserAccount(
        id,
        email,
        passwordHash,
        displayName,
        role,
        status,
        true,
        preferences,
        failedLoginAttempts,
        lockedUntil,
        createdAt,
        now);
  }

  private static Map<String, Object> copyPreferences(Map<String, Object> source) {
    if (source == null || source.isEmpty()) {
      return Map.of();
    }
    return Collections.unmodifiableMap(new LinkedHashMap<>(source));
  }
}
