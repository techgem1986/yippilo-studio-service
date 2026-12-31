package com.yippilo.studio.domain.video;

import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.Branding;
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
    UUID userId,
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
    String captionStyle,
    boolean brandWatermark,
    UUID createdBy,
    Instant createdAt,
    Instant updatedAt,
    Branding branding) {

  /** Convenience constructor for callers that predate the branding step (branding off). */
  public VideoProject(
      UUID id,
      UUID userId,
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
      String captionStyle,
      boolean brandWatermark,
      UUID createdBy,
      Instant createdAt,
      Instant updatedAt) {
    this(
        id,
        userId,
        seriesId,
        scriptId,
        title,
        productionStatus,
        aspectRatio,
        resolution,
        fps,
        manifestRevision,
        musicTrackId,
        narrationTrackId,
        subtitleStyle,
        captionStyle,
        brandWatermark,
        createdBy,
        createdAt,
        updatedAt,
        Branding.NONE);
  }

  public static final int MAX_TITLE_LENGTH = 200;

  public VideoProject {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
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
    String rawCaptionStyle = captionStyle == null ? "" : captionStyle.trim();
    captionStyle =
        rawCaptionStyle.isEmpty()
            ? ""
            : CaptionStyleCatalog.find(rawCaptionStyle)
                .map(CaptionStyleCatalog.CaptionStyleSpec::id)
                .orElseThrow(() ->
                    new IllegalArgumentException("captionStyle is not a known caption style"));
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
    branding = branding == null ? Branding.NONE : branding;
  }

  public VideoProject withStatus(VideoProductionStatus status, Instant now) {
    return new VideoProject(
        id,
        userId,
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
        captionStyle,
        brandWatermark,
        createdBy,
        createdAt,
        now,
        branding);
  }

  public VideoProject withRevision(int newRevision, Instant now) {
    return new VideoProject(
        id,
        userId,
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
        captionStyle,
        brandWatermark,
        createdBy,
        createdAt,
        now,
        branding);
  }
}
