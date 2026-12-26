package com.yippilo.studio.domain.video;

import com.yippilo.studio.domain.content.AspectRatio;
import java.util.Locale;
import java.util.Optional;

/**
 * Render size presets (FR-VID-013/014). Pixel dimensions depend on the project aspect ratio: 720p
 * is 1280×720 landscape, 720×720 square and 720×1280 portrait; 1080p scales the same way.
 */
public enum VideoResolution {
  P720("720p", 720, 1280, 1280, 720, 720),
  P1080("1080p", 1080, 1920, 1920, 1080, 1080);

  private final String label;
  private final int portraitWidth;
  private final int portraitHeight;
  private final int landscapeWidth;
  private final int landscapeHeight;
  private final int square;

  VideoResolution(
      String label,
      int portraitWidth,
      int portraitHeight,
      int landscapeWidth,
      int landscapeHeight,
      int square) {
    this.label = label;
    this.portraitWidth = portraitWidth;
    this.portraitHeight = portraitHeight;
    this.landscapeWidth = landscapeWidth;
    this.landscapeHeight = landscapeHeight;
    this.square = square;
  }

  public String label() {
    return label;
  }

  public int width(AspectRatio ratio) {
    return switch (ratio) {
      case PORTRAIT -> portraitWidth;
      case LANDSCAPE -> landscapeWidth;
      case SQUARE -> square;
    };
  }

  public int height(AspectRatio ratio) {
    return switch (ratio) {
      case PORTRAIT -> portraitHeight;
      case LANDSCAPE -> landscapeHeight;
      case SQUARE -> square;
    };
  }

  public static VideoResolution parse(String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("resolution is required");
    }
    String trimmed = value.trim().toLowerCase(Locale.ROOT);
    for (VideoResolution resolution : values()) {
      if (resolution.label.equals(trimmed) || resolution.name().equalsIgnoreCase(trimmed)) {
        return resolution;
      }
    }
    throw new IllegalArgumentException("resolution must be 720p or 1080p");
  }

  public static Optional<VideoResolution> tryParse(String value) {
    try {
      return Optional.of(parse(value));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
