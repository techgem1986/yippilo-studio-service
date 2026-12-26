package com.yippilo.studio.domain.video;

import java.util.Locale;
import java.util.Optional;

/** Encoder effort profile for a render (OpenAPI RenderRequest.quality). */
public enum RenderQuality {
  DRAFT,
  STANDARD,
  HIGH;

  public static Optional<RenderQuality> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(RenderQuality.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
