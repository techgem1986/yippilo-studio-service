package com.yippilo.studio.domain.social;

import java.time.Instant;

/** Workspace media-delivery settings (SRS §3.2): mode, optional public base URL and signed TTL. */
public record MediaDeliveryConfig(
    java.util.UUID workspaceId,
    MediaDeliveryMode mode,
    String publicBaseUrl,
    int signedUrlTtlSeconds,
    Instant reachabilityVerifiedAt,
    Instant updatedAt) {

  public MediaDeliveryConfig {
    java.util.Objects.requireNonNull(workspaceId, "workspaceId");
    java.util.Objects.requireNonNull(mode, "mode");
    if (signedUrlTtlSeconds < 60 || signedUrlTtlSeconds > 86400) {
      throw new IllegalArgumentException("signedUrlTtlSeconds must be between 60 and 86400");
    }
    publicBaseUrl = publicBaseUrl == null || publicBaseUrl.isBlank() ? null : publicBaseUrl.trim();
    if (publicBaseUrl != null && !publicBaseUrl.startsWith("https://")) {
      throw new IllegalArgumentException("publicBaseUrl must be an https URL");
    }
  }
}
