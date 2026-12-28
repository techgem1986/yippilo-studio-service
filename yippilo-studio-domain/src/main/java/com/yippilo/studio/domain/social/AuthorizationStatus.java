package com.yippilo.studio.domain.social;

import java.util.Locale;
import java.util.Optional;

/** OAuth authorization state of a connected social account (FR-SOC-010). */
public enum AuthorizationStatus {
  CONNECTED,
  EXPIRED,
  PENDING,
  REVOKED;

  public static Optional<AuthorizationStatus> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(AuthorizationStatus.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
