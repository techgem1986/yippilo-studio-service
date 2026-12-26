package com.yippilo.studio.domain.video;

import java.util.Locale;
import java.util.Optional;

/** Transition from a scene into the next scene (FR-VID-005). */
public enum TransitionKind {
  CUT,
  FADE,
  WIPE;

  public static Optional<TransitionKind> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(TransitionKind.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
