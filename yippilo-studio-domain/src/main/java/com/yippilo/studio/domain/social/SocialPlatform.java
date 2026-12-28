package com.yippilo.studio.domain.social;

import java.util.Locale;
import java.util.Optional;

/** Publishing destinations (FR-SOC-001/004/007, OpenAPI platform enum). */
public enum SocialPlatform {
  YOUTUBE("youtube", "Google"),
  FACEBOOK("facebook", "Meta"),
  INSTAGRAM("instagram", "Meta");

  private final String wire;
  private final String oauthProvider;

  SocialPlatform(String wire, String oauthProvider) {
    this.wire = wire;
    this.oauthProvider = oauthProvider;
  }

  public String wire() {
    return wire;
  }

  public String oauthProvider() {
    return oauthProvider;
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
