package com.yippilo.studio.domain.automation;

import java.util.Locale;
import java.util.Optional;

/** Recurrence of a series automation schedule (FR-AUTO-004). */
public enum AutomationFrequency {
  DAILY,
  WEEKLY;

  public static Optional<AutomationFrequency> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(AutomationFrequency.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
