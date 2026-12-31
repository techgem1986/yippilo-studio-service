package com.yippilo.studio.domain.video;

import com.yippilo.studio.domain.content.AspectRatio;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One immutable render attempt of a video project (SRS §6.1 video_renders, FR-VID-015/016). A
 * successful render is never overwritten: retries create new attempts and leave earlier attempts
 * (and their failure reasons) in the history.
 */
public record VideoRender(
    UUID id,
    UUID projectId,
    UUID userId,
    int version,
    RenderStatus status,
    int manifestRevision,
    RenderQuality quality,
    AspectRatio aspectRatio,
    VideoResolution resolution,
    int fps,
    String renderer,
    UUID jobId,
    UUID retriedFromRenderId,
    String outputObjectKey,
    String thumbnailObjectKey,
    String outputContentType,
    Long outputSizeBytes,
    BigDecimal durationSeconds,
    String failedReason,
    Instant startedAt,
    Instant finishedAt,
    UUID createdBy,
    Instant createdAt,
    Map<String, Object> qualityReport) {

  public static final String RENDERER_FFMPEG = "FFMPEG";
  public static final int MAX_FAILURE_REASON_LENGTH = 500;

  /** Render without a stored publish-quality report (evaluated later by the quality gate). */
  public VideoRender(
      UUID id,
      UUID projectId,
      UUID userId,
      int version,
      RenderStatus status,
      int manifestRevision,
      RenderQuality quality,
      AspectRatio aspectRatio,
      VideoResolution resolution,
      int fps,
      String renderer,
      UUID jobId,
      UUID retriedFromRenderId,
      String outputObjectKey,
      String thumbnailObjectKey,
      String outputContentType,
      Long outputSizeBytes,
      BigDecimal durationSeconds,
      String failedReason,
      Instant startedAt,
      Instant finishedAt,
      UUID createdBy,
      Instant createdAt) {
    this(
        id,
        projectId,
        userId,
        version,
        status,
        manifestRevision,
        quality,
        aspectRatio,
        resolution,
        fps,
        renderer,
        jobId,
        retriedFromRenderId,
        outputObjectKey,
        thumbnailObjectKey,
        outputContentType,
        outputSizeBytes,
        durationSeconds,
        failedReason,
        startedAt,
        finishedAt,
        createdBy,
        createdAt,
        Map.of());
  }

  public VideoRender {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(projectId, "projectId");
    Objects.requireNonNull(userId, "userId");
    if (version < 1) {
      throw new IllegalArgumentException("version must be >= 1");
    }
    Objects.requireNonNull(status, "status");
    if (manifestRevision < 1) {
      throw new IllegalArgumentException("manifestRevision must be >= 1");
    }
    Objects.requireNonNull(quality, "quality");
    Objects.requireNonNull(aspectRatio, "aspectRatio");
    Objects.requireNonNull(resolution, "resolution");
    if (fps != 24 && fps != 30) {
      throw new IllegalArgumentException("fps must be 24 or 30");
    }
    renderer = renderer == null || renderer.isBlank() ? RENDERER_FFMPEG : renderer.trim();
    if (outputSizeBytes != null && outputSizeBytes < 0) {
      throw new IllegalArgumentException("outputSizeBytes must be >= 0");
    }
    if (durationSeconds != null && durationSeconds.signum() < 0) {
      throw new IllegalArgumentException("durationSeconds must be >= 0");
    }
    if (failedReason != null) {
      String trimmed = failedReason.trim();
      failedReason =
          trimmed.length() > MAX_FAILURE_REASON_LENGTH
              ? trimmed.substring(0, MAX_FAILURE_REASON_LENGTH)
              : trimmed;
      if (failedReason.isEmpty()) {
        failedReason = null;
      }
    }
    Objects.requireNonNull(createdAt, "createdAt");
    qualityReport =
        qualityReport == null
            ? Map.of()
            : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(qualityReport));
  }

  /** Same render attempt carrying the publish-quality report produced by the quality gate. */
  public VideoRender withQualityReport(Map<String, Object> report) {
    return new VideoRender(
        id,
        projectId,
        userId,
        version,
        status,
        manifestRevision,
        quality,
        aspectRatio,
        resolution,
        fps,
        renderer,
        jobId,
        retriedFromRenderId,
        outputObjectKey,
        thumbnailObjectKey,
        outputContentType,
        outputSizeBytes,
        durationSeconds,
        failedReason,
        startedAt,
        finishedAt,
        createdBy,
        createdAt,
        report);
  }

  public VideoRender running(Instant now) {
    if (status != RenderStatus.QUEUED && status != RenderStatus.RUNNING) {
      throw new IllegalStateException("Only a queued render can enter RUNNING");
    }
    return new VideoRender(
        id,
        projectId,
        userId,
        version,
        RenderStatus.RUNNING,
        manifestRevision,
        quality,
        aspectRatio,
        resolution,
        fps,
        renderer,
        jobId,
        retriedFromRenderId,
        outputObjectKey,
        thumbnailObjectKey,
        outputContentType,
        outputSizeBytes,
        durationSeconds,
        null,
        startedAt == null ? now : startedAt,
        finishedAt,
        createdBy,
        createdAt,
        qualityReport);
  }

  public VideoRender succeeded(
      String outputKey,
      String thumbnailKey,
      String contentType,
      long sizeBytes,
      BigDecimal renderedDurationSeconds,
      Instant now) {
    if (status != RenderStatus.RUNNING || outputObjectKey != null) {
      throw new IllegalStateException("A render can only succeed once from RUNNING");
    }
    if (outputKey == null || outputKey.isBlank()) {
      throw new IllegalArgumentException("outputKey is required");
    }
    return new VideoRender(
        id,
        projectId,
        userId,
        version,
        RenderStatus.SUCCEEDED,
        manifestRevision,
        quality,
        aspectRatio,
        resolution,
        fps,
        renderer,
        jobId,
        retriedFromRenderId,
        outputKey,
        thumbnailKey,
        contentType,
        sizeBytes,
        renderedDurationSeconds,
        null,
        startedAt,
        now,
        createdBy,
        createdAt,
        qualityReport);
  }

  public VideoRender failed(String reason, Instant now) {
    if (status == RenderStatus.SUCCEEDED) {
      throw new IllegalStateException("A successful render cannot be marked failed");
    }
    return new VideoRender(
        id,
        projectId,
        userId,
        version,
        RenderStatus.FAILED,
        manifestRevision,
        quality,
        aspectRatio,
        resolution,
        fps,
        renderer,
        jobId,
        retriedFromRenderId,
        outputObjectKey,
        thumbnailObjectKey,
        outputContentType,
        outputSizeBytes,
        durationSeconds,
        reason == null || reason.isBlank() ? "RENDER_FAILED" : reason,
        startedAt,
        now,
        createdBy,
        createdAt,
        qualityReport);
  }
}
