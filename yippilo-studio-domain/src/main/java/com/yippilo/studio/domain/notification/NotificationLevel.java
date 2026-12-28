package com.yippilo.studio.domain.notification;

import java.util.Locale;
import java.util.Optional;

/** Severity of a persisted workspace notification (FR-AUTO-012). */
public enum NotificationLevel {
  INFO,
  SUCCESS,
  WARNING,
  ERROR;

  public static Optional<NotificationLevel> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(NotificationLevel.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
