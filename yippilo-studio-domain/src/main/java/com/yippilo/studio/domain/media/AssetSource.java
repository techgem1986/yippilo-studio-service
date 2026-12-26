package com.yippilo.studio.domain.media;

import java.util.Locale;
import java.util.Optional;

/** Where a media asset came from (FR-MEDIA-004/011, OpenAPI MediaAsset.source). */
public enum AssetSource {
  AI,
  UPLOAD,
  STOCK;

  public static Optional<AssetSource> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(AssetSource.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
