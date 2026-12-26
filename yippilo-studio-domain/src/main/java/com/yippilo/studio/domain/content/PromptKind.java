package com.yippilo.studio.domain.content;

import java.util.Locale;

/** Kinds of prompt templates (FR-CONT-011). */
public enum PromptKind {
  TOPIC,
  SCRIPT,
  REWRITE,
  HOOK,
  METADATA;

  public static PromptKind parse(String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("kind is required");
    }
    try {
      return PromptKind.valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("kind must be TOPIC, SCRIPT, REWRITE, HOOK or METADATA");
    }
  }
}
