package com.yippilo.studio.domain.video;

import java.util.Locale;
import java.util.Optional;

/** Subtitle rendering style (FR-VID-007). */
public enum SubtitleStyle {
  CAPTION_BLOCK,
  WORD_BY_WORD;

  public static Optional<SubtitleStyle> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(SubtitleStyle.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
