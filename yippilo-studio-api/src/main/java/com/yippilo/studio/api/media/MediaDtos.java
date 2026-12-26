package com.yippilo.studio.api.media;

import com.yippilo.studio.domain.media.MediaAsset;
import com.yippilo.studio.domain.media.MediaAssetVersion;
import com.yippilo.studio.domain.shared.PageResult;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request/response DTOs for the media library and media generation endpoints (OpenAPI Media). */
public final class MediaDtos {

  private MediaDtos() {}

  public record MediaAssetResponse(
      UUID id,
      UUID workspaceId,
      String kind,
      String label,
      String prompt,
      UUID providerId,
      UUID modelId,
      String source,
      String licensing,
      String attribution,
      String provenance,
      String contentType,
      long sizeBytes,
      Integer width,
      Integer height,
      BigDecimal durationSeconds,
      BigDecimal costUsd,
      String costType,
      int currentVersion,
      UUID seriesId,
      UUID scriptId,
      UUID sceneId,
      Instant createdAt,
      Instant updatedAt) {

    public static MediaAssetResponse from(MediaAsset asset) {
      return new MediaAssetResponse(
          asset.id(),
          asset.workspaceId(),
          asset.kind().name(),
          asset.label(),
          asset.prompt(),
          asset.providerId(),
          asset.modelId(),
          asset.source().name(),
          asset.licensing(),
          asset.attribution(),
          asset.provenance(),
          asset.contentType(),
          asset.sizeBytes(),
          asset.width(),
          asset.height(),
          asset.durationSeconds(),
          asset.costUsd(),
          asset.costType().name(),
          asset.currentVersion(),
          asset.seriesId(),
          asset.scriptId(),
          asset.sceneId(),
          asset.createdAt(),
          asset.updatedAt());
    }
  }

  public record MediaAssetPageResponse(
      List<MediaAssetResponse> items, int page, int size, long totalElements) {

    public static MediaAssetPageResponse from(PageResult<MediaAsset> result) {
      return new MediaAssetPageResponse(
          result.items().stream().map(MediaAssetResponse::from).toList(),
          result.page(),
          result.size(),
          result.totalElements());
    }
  }

  public record MediaVersionResponse(
      UUID id,
      UUID assetId,
      int version,
      String objectKey,
      String contentType,
      long sizeBytes,
      String checksumSha256,
      String provenance,
      String licensing,
      String attribution,
      Map<String, Object> metadata,
      Instant createdAt) {

    public static MediaVersionResponse from(MediaAssetVersion version) {
      return new MediaVersionResponse(
          version.id(),
          version.assetId(),
          version.version(),
          version.objectKey(),
          version.contentType(),
          version.sizeBytes(),
          version.checksumSha256(),
          version.provenance(),
          version.licensing(),
          version.attribution(),
          version.metadata(),
          version.createdAt());
    }
  }

  /** Shared generation request for images, video clips and audio endpoints. */
  public record GenerateMediaRequest(
      UUID seriesId,
      UUID scriptId,
      UUID sceneId,
      @Size(max = 4000) String prompt,
      @Size(max = 20000) String text,
      String kind,
      @Min(1) @Max(300) Integer durationSeconds,
      @Size(max = 120) String style,
      @Min(64) @Max(4096) Integer width,
      @Min(64) @Max(4096) Integer height,
      @Size(max = 120) String voice,
      @Size(max = 16) String language,
      UUID assetId,
      @Size(max = 120) String idempotencyKey) {}

  public record RegenerateMediaRequest(@Size(max = 120) String idempotencyKey) {}
}
