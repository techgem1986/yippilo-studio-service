package com.yippilo.studio.domain.content;

import java.util.Locale;

/** Output aspect ratios supported by the renderer (FR-VID-013). */
public enum AspectRatio {
  PORTRAIT("9:16"),
  LANDSCAPE("16:9"),
  SQUARE("1:1");

  private final String value;

  AspectRatio(String value) {
    this.value = value;
  }

  /** Wire value used by the API and manifest ("9:16", "16:9", "1:1"). */
  public String value() {
    return value;
  }

  public static AspectRatio parse(String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("aspectRatio is required");
    }
    String trimmed = value.trim();
    for (AspectRatio ratio : values()) {
      if (ratio.value.equals(trimmed) || ratio.name().equalsIgnoreCase(trimmed)) {
        return ratio;
      }
    }
    throw new IllegalArgumentException("aspectRatio must be 9:16, 16:9 or 1:1");
  }

  public static AspectRatio require(AspectRatio value) {
    if (value == null) {
      throw new IllegalArgumentException("aspectRatio is required");
    }
    return value;
  }

  public String lower() {
    return value.toLowerCase(Locale.ROOT);
  }
}
