package com.yippilo.studio.api.video;

import com.yippilo.studio.application.video.VideoProjectService.ProjectDetail;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoScene;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Request/response DTOs for video projects, scene manifests and render records (OpenAPI Videos).
 */
public final class VideoDtos {

  private VideoDtos() {}

  public record VideoSceneResponse(
      UUID id,
      int sceneNumber,
      BigDecimal durationSeconds,
      String visualType,
      UUID assetId,
      String motionEffect,
      String transition,
      String narration,
      String subtitle) {

    public static VideoSceneResponse from(VideoScene scene) {
      return new VideoSceneResponse(
          scene.id(),
          scene.sceneNumber(),
          scene.durationSeconds(),
          scene.visualType().name(),
          scene.assetId(),
          scene.motionEffect().name(),
          scene.transition().name(),
          scene.narration(),
          scene.subtitle());
    }
  }

  public record RenderRecordResponse(
      UUID id,
      int version,
      String status,
      int manifestRevision,
      String quality,
      String aspectRatio,
      String resolution,
      int fps,
      String renderer,
      BigDecimal durationSeconds,
      Long sizeBytes,
      BigDecimal sizeMb,
      String format,
      UUID jobId,
      UUID retriedFromRenderId,
      boolean outputAvailable,
      boolean thumbnailAvailable,
      String failedReason,
      Instant startedAt,
      Instant finishedAt,
      Instant createdAt) {

    public static RenderRecordResponse from(VideoRender render) {
      BigDecimal sizeMb =
          render.outputSizeBytes() == null
              ? null
              : BigDecimal.valueOf(render.outputSizeBytes())
                  .divide(BigDecimal.valueOf(1024L * 1024L), 2, RoundingMode.HALF_UP);
      return new RenderRecordResponse(
          render.id(),
          render.version(),
          render.status().name(),
          render.manifestRevision(),
          render.quality().name(),
          render.aspectRatio().value(),
          render.resolution().label(),
          render.fps(),
          render.renderer(),
          render.durationSeconds(),
          render.outputSizeBytes(),
          sizeMb,
          "mp4",
          render.jobId(),
          render.retriedFromRenderId(),
          render.outputObjectKey() != null && !render.outputObjectKey().isBlank(),
          render.thumbnailObjectKey() != null && !render.thumbnailObjectKey().isBlank(),
          render.failedReason(),
          render.startedAt(),
          render.finishedAt(),
          render.createdAt());
    }
  }

  public record VideoProjectResponse(
      UUID id,
      UUID workspaceId,
      UUID seriesId,
      UUID scriptId,
      String title,
      String productionStatus,
      String aspectRatio,
      String resolution,
      int fps,
      int manifestRevision,
      List<VideoSceneResponse> scenes,
      List<RenderRecordResponse> renders,
      UUID musicTrackId,
      UUID narrationTrackId,
      String subtitleStyle,
      boolean brandWatermark,
      Instant createdAt,
      Instant updatedAt) {

    public static VideoProjectResponse from(ProjectDetail detail) {
      VideoProject project = detail.project();
      return new VideoProjectResponse(
          project.id(),
          project.workspaceId(),
          project.seriesId(),
          project.scriptId(),
          project.title(),
          project.productionStatus().name(),
          project.aspectRatio().value(),
          project.resolution().label(),
          project.fps(),
          project.manifestRevision(),
          detail.scenes().stream().map(VideoSceneResponse::from).toList(),
          detail.renders().stream().map(RenderRecordResponse::from).toList(),
          project.musicTrackId(),
          project.narrationTrackId(),
          project.subtitleStyle().name(),
          project.brandWatermark(),
          project.createdAt(),
          project.updatedAt());
    }
  }

  public record CreateVideoRequest(@NotNull UUID scriptId, @Size(max = 200) String title) {}

  public record UpdateVideoRequest(
      @Size(max = 200) String title,
      String aspectRatio,
      String resolution,
      Integer fps,
      String subtitleStyle,
      Boolean brandWatermark,
      UUID musicTrackId,
      Boolean clearMusicTrack,
      UUID narrationTrackId,
      Boolean clearNarrationTrack) {}

  public record ManifestSceneRequest(
      UUID id,
      BigDecimal durationSeconds,
      String visualType,
      UUID assetId,
      String motionEffect,
      String transition,
      String narration,
      String subtitle) {}

  public record SceneManifestRequest(
      Integer revision,
      String aspectRatio,
      String resolution,
      Integer fps,
      @NotEmpty List<ManifestSceneRequest> scenes) {}

  public record AddSceneRequest(
      @NotNull UUID assetId, BigDecimal durationSeconds, @Size(max = 4000) String subtitle) {}

  public record UpdateSceneRequest(
      BigDecimal durationSeconds,
      UUID assetId,
      String motionEffect,
      String transition,
      String narration,
      String subtitle) {}

  public record ReorderScenesRequest(@NotNull List<UUID> sceneIds) {}

  public record RenderRequest(String quality, @Size(max = 120) String idempotencyKey) {}
}
