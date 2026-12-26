package com.yippilo.studio.domain.video;

import java.util.Locale;
import java.util.Optional;

/** Scene motion effects applied by the FFmpeg renderer (FR-VID-004). */
public enum MotionEffect {
  NONE,
  SLOW_ZOOM_IN,
  SLOW_ZOOM_OUT,
  PAN_LEFT,
  PAN_RIGHT;

  public static Optional<MotionEffect> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(MotionEffect.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
