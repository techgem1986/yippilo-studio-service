package com.yippilo.studio.domain.media;

import com.yippilo.studio.domain.provider.CostType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A media asset record (SRS §6.1 media_assets, FR-MEDIA-001..011). Metadata lives in PostgreSQL;
 * the binary content is stored in object storage and referenced by {@link MediaAssetVersion} object
 * keys. Provenance (source, licensing, attribution and a human-readable summary) is always retained
 * so generated and uploaded assets remain auditable.
 */
public record MediaAsset(
    UUID id,
    UUID workspaceId,
    MediaKind kind,
    String label,
    String prompt,
    UUID providerId,
    UUID modelId,
    AssetSource source,
    String licensing,
    String attribution,
    String provenance,
    String contentType,
    long sizeBytes,
    Integer width,
    Integer height,
    BigDecimal durationSeconds,
    BigDecimal costUsd,
    CostType costType,
    int currentVersion,
    UUID seriesId,
    UUID scriptId,
    UUID sceneId,
    UUID createdBy,
    Instant createdAt,
    Instant updatedAt) {

  public static final int MAX_LABEL_LENGTH = 160;
  public static final int MAX_PROMPT_LENGTH = 4000;
  public static final int MAX_PROVENANCE_LENGTH = 2000;
  public static final int MAX_DIMENSION = 16384;
  public static final BigDecimal MAX_DURATION_SECONDS = BigDecimal.valueOf(86400);

  public MediaAsset {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(kind, "kind");
    label = label == null ? "" : label.trim();
    if (label.isEmpty() || label.length() > MAX_LABEL_LENGTH) {
      throw new IllegalArgumentException("label must be 1..160 characters");
    }
    prompt = prompt == null ? "" : prompt.trim();
    if (prompt.length() > MAX_PROMPT_LENGTH) {
      throw new IllegalArgumentException("prompt must be at most 4000 characters");
    }
    Objects.requireNonNull(source, "source");
    licensing = blankToNull(licensing);
    if (licensing != null && licensing.length() > 200) {
      throw new IllegalArgumentException("licensing must be at most 200 characters");
    }
    attribution = blankToNull(attribution);
    if (attribution != null && attribution.length() > 500) {
      throw new IllegalArgumentException("attribution must be at most 500 characters");
    }
    provenance = provenance == null ? "" : provenance.trim();
    if (provenance.isEmpty() || provenance.length() > MAX_PROVENANCE_LENGTH) {
      throw new IllegalArgumentException("provenance must be 1..2000 characters");
    }
    contentType = contentType == null ? "" : contentType.trim();
    if (contentType.isEmpty() || contentType.length() > 120) {
      throw new IllegalArgumentException("contentType must be 1..120 characters");
    }
    if (sizeBytes < 0) {
      throw new IllegalArgumentException("sizeBytes must be >= 0");
    }
    if (width != null && (width < 1 || width > MAX_DIMENSION)) {
      throw new IllegalArgumentException("width must be between 1 and 16384");
    }
    if (height != null && (height < 1 || height > MAX_DIMENSION)) {
      throw new IllegalArgumentException("height must be between 1 and 16384");
    }
    if (durationSeconds != null) {
      if (durationSeconds.signum() < 0 || durationSeconds.compareTo(MAX_DURATION_SECONDS) > 0) {
        throw new IllegalArgumentException("durationSeconds must be between 0 and 86400");
      }
    }
    costUsd =
        costUsd == null
            ? BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP)
            : costUsd.setScale(6, RoundingMode.HALF_UP);
    if (costUsd.signum() < 0) {
      throw new IllegalArgumentException("costUsd must be >= 0");
    }
    Objects.requireNonNull(costType, "costType");
    if (currentVersion < 1) {
      throw new IllegalArgumentException("currentVersion must be >= 1");
    }
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  /**
   * Returns the asset pointing at a newly stored immutable version: the described metadata is
   * replaced by the new version's snapshot and {@code currentVersion} is advanced.
   */
  public MediaAsset withVersionSnapshot(
      int newVersion,
      String newContentType,
      long newSizeBytes,
      Integer newWidth,
      Integer newHeight,
      BigDecimal newDurationSeconds,
      String newProvenance,
      String newLicensing,
      String newAttribution,
      BigDecimal newCostUsd,
      CostType newCostType,
      Instant now) {
    return new MediaAsset(
        id,
        workspaceId,
        kind,
        label,
        prompt,
        providerId,
        modelId,
        source,
        newLicensing,
        newAttribution,
        newProvenance,
        newContentType,
        newSizeBytes,
        newWidth,
        newHeight,
        newDurationSeconds,
        newCostUsd,
        newCostType,
        newVersion,
        seriesId,
        scriptId,
        sceneId,
        createdBy,
        createdAt,
        now);
  }

  private static String blankToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
