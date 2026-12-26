package com.yippilo.studio.domain.video;

import java.util.Locale;
import java.util.Optional;

/** The kind of visual a scene renders (FR-VID-002/003). */
public enum VisualType {
  IMAGE,
  VIDEO;

  public static Optional<VisualType> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(VisualType.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
