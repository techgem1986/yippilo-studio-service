package com.yippilo.studio.domain.media;

import java.util.Locale;
import java.util.Optional;

/**
 * Media asset modalities in the media library (FR-MEDIA-001..011, OpenAPI MediaAsset.kind). Audio
 * narration tracks use {@link #AUDIO}, generated background music uses {@link #MUSIC} and generated
 * subtitle tracks use {@link #SUBTITLE}.
 */
public enum MediaKind {
  IMAGE,
  VIDEO_CLIP,
  AUDIO,
  MUSIC,
  SUBTITLE;

  public static Optional<MediaKind> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(MediaKind.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }

  /** True for kinds that can be stored as a media "track" (audio/subtitle track records). */
  public boolean isTrack() {
    return this == AUDIO || this == MUSIC || this == SUBTITLE;
  }
}
