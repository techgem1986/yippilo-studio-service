package com.yippilo.studio.domain.automation;

import java.util.Locale;
import java.util.Optional;

/**
 * Approval gate setting for one automation step (FR-AUTO-007): {@code MANUAL} stops the workflow so
 * a person approves; {@code AUTOMATIC} lets the workflow continue unattended.
 */
public enum AutomationApprovalMode {
  MANUAL,
  AUTOMATIC;

  public static Optional<AutomationApprovalMode> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(AutomationApprovalMode.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
