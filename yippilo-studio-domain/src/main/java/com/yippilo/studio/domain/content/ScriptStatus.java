package com.yippilo.studio.domain.content;

import java.util.Locale;

/** Script approval lifecycle (FR-CONT-009/010). */
public enum ScriptStatus {
  DRAFT,
  APPROVED,
  REJECTED;

  public static ScriptStatus parse(String value) {
    try {
      return ScriptStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (RuntimeException exception) {
      throw new IllegalArgumentException("Unknown script status: " + value);
    }
  }
}
