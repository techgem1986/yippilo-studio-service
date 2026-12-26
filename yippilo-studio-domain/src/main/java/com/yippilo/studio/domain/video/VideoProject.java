package com.yippilo.studio.domain.video;

import com.yippilo.studio.domain.content.AspectRatio;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A video project whose scene manifest is the rendering source of truth (SRS §6.1 video_projects,
 * FR-VID-001..016). Project settings that affect the render bump {@code manifestRevision} so that
 * idempotent render requests keyed on the revision never replay a stale output.
 */
public record VideoProject(
    UUID id,
    UUID workspaceId,
    UUID seriesId,
    UUID scriptId,
    String title,
    VideoProductionStatus productionStatus,
    AspectRatio aspectRatio,
    VideoResolution resolution,
    int fps,
    int manifestRevision,
    UUID musicTrackId,
    UUID narrationTrackId,
    SubtitleStyle subtitleStyle,
    boolean brandWatermark,
    UUID createdBy,
    Instant createdAt,
    Instant updatedAt) {

  public static final int MAX_TITLE_LENGTH = 200;

  public VideoProject {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    title = title == null ? "" : title.trim();
    if (title.isEmpty() || title.length() > MAX_TITLE_LENGTH) {
      throw new IllegalArgumentException("title must be 1..200 characters");
    }
    Objects.requireNonNull(productionStatus, "productionStatus");
    Objects.requireNonNull(aspectRatio, "aspectRatio");
    Objects.requireNonNull(resolution, "resolution");
    if (fps != 24 && fps != 30) {
      throw new IllegalArgumentException("fps must be 24 or 30");
    }
    if (manifestRevision < 1) {
      throw new IllegalArgumentException("manifestRevision must be >= 1");
    }
    Objects.requireNonNull(subtitleStyle, "subtitleStyle");
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public VideoProject withStatus(VideoProductionStatus status, Instant now) {
    return new VideoProject(
        id,
        workspaceId,
        seriesId,
        scriptId,
        title,
        status,
        aspectRatio,
        resolution,
        fps,
        manifestRevision,
        musicTrackId,
        narrationTrackId,
        subtitleStyle,
        brandWatermark,
        createdBy,
        createdAt,
        now);
  }

  public VideoProject withRevision(int newRevision, Instant now) {
    return new VideoProject(
        id,
        workspaceId,
        seriesId,
        scriptId,
        title,
        productionStatus,
        aspectRatio,
        resolution,
        fps,
        newRevision,
        musicTrackId,
        narrationTrackId,
        subtitleStyle,
        brandWatermark,
        createdBy,
        createdAt,
        now);
  }
}
