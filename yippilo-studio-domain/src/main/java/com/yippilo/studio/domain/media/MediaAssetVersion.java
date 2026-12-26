package com.yippilo.studio.domain.media;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable version of a media asset's stored object (FR-MEDIA-010, SRS §6.1 media_variants). Every
 * regeneration appends a new version; earlier versions and their provenance are never overwritten.
 * {@code metadata} carries the generation/upload parameters needed to regenerate the asset (JSONB
 * in PostgreSQL).
 */
public record MediaAssetVersion(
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
    UUID createdBy,
    java.time.Instant createdAt) {

  public MediaAssetVersion {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(assetId, "assetId");
    if (version < 1) {
      throw new IllegalArgumentException("version must be >= 1");
    }
    objectKey = objectKey == null ? "" : objectKey.trim();
    if (objectKey.isEmpty() || objectKey.length() > 500) {
      throw new IllegalArgumentException("objectKey must be 1..500 characters");
    }
    if (objectKey.startsWith("/") || objectKey.contains("..") || objectKey.contains("\\")) {
      throw new IllegalArgumentException("objectKey must be a relative, traversal-free key");
    }
    contentType = contentType == null ? "" : contentType.trim();
    if (contentType.isEmpty() || contentType.length() > 120) {
      throw new IllegalArgumentException("contentType must be 1..120 characters");
    }
    if (sizeBytes < 0) {
      throw new IllegalArgumentException("sizeBytes must be >= 0");
    }
    checksumSha256 = checksumSha256 == null ? "" : checksumSha256.trim();
    if (!checksumSha256.matches("[a-f0-9]{64}")) {
      throw new IllegalArgumentException("checksumSha256 must be a lowercase hex SHA-256 digest");
    }
    provenance = provenance == null ? "" : provenance.trim();
    if (provenance.isEmpty() || provenance.length() > 2000) {
      throw new IllegalArgumentException("provenance must be 1..2000 characters");
    }
    licensing = blankToNull(licensing);
    if (licensing != null && licensing.length() > 200) {
      throw new IllegalArgumentException("licensing must be at most 200 characters");
    }
    attribution = blankToNull(attribution);
    if (attribution != null && attribution.length() > 500) {
      throw new IllegalArgumentException("attribution must be at most 500 characters");
    }
    metadata =
        metadata == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
    Objects.requireNonNull(createdAt, "createdAt");
  }

  private static String blankToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
