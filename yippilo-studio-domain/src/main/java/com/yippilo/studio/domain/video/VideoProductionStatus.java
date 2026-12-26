package com.yippilo.studio.domain.video;

import java.util.Locale;
import java.util.Optional;

/** Lifecycle of a video project (OpenAPI VideoProject.productionStatus, FR-VID-001/016). */
public enum VideoProductionStatus {
  DRAFT,
  GENERATING,
  RENDER_QUEUED,
  RENDERING,
  READY,
  FAILED;

  public static Optional<VideoProductionStatus> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(VideoProductionStatus.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
