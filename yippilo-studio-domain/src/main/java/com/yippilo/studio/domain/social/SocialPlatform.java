package com.yippilo.studio.domain.social;

import java.util.Locale;
import java.util.Optional;

/** Publishing destinations (FR-SOC-001/004/007, OpenAPI platform enum). */
public enum SocialPlatform {
  YOUTUBE("youtube"),
  FACEBOOK("facebook"),
  INSTAGRAM("instagram");

  private final String wire;

  SocialPlatform(String wire) {
    this.wire = wire;
  }

  public String wire() {
    return wire;
  }

  public static Optional<SocialPlatform> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    String normalized = value.trim().toUpperCase(Locale.ROOT);
    for (SocialPlatform platform : values()) {
      if (platform.wire.equals(value.trim().toLowerCase(Locale.ROOT))
          || platform.name().equals(normalized)) {
        return Optional.of(platform);
      }
    }
    return Optional.empty();
  }
}
