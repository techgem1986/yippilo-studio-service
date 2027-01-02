package com.yippilo.studio.application.social.port;

import java.time.Duration;
import java.time.Instant;

/**
 * Media-delivery port (SRS §3.2, T052): produces an expiring URL for a rendered video before a
 * publishing provider uploads it. Platforms that fetch the video themselves get a temporary copy in
 * the staging bucket, which is deleted once publishing is over.
 */
public interface MediaDeliveryPort {

  /** Copies the rendered object to the staging bucket and returns an expiring public URL. */
  DeliveredMedia stage(String objectKey, String contentType, Duration ttl);

  /**
   * Delivers an expiring URL that this service itself can fetch (same-network storage endpoint),
   * for providers whose upload is carried out by the service.
   */
  DeliveredMedia deliverInternal(String objectKey, String contentType, Duration ttl);

  /** Validates that a produced URL is reachable (200/206, video content type). */
  Reachability checkReachable(String url);

  /** Deletes the staged copy, if any (best effort). */
  void revoke(DeliveredMedia media);

  /** Deletes staged copies left behind before {@code cutoff}; returns how many were removed. */
  int purgeStaged(Instant cutoff);

  /** Expiring media URL handed to a provider; {@code revokeToken} names the staged copy. */
  record DeliveredMedia(
      String url, String mode, Instant expiresAt, String revokeToken, String objectKey) {}

  /** Reachability result with status and detail. */
  record Reachability(boolean reachable, int httpStatus, String detail) {}

  /** Raised when media delivery cannot produce a usable URL. */
  class MediaDeliveryException extends RuntimeException {
    private final String failureCode;

    public MediaDeliveryException(String failureCode, String message) {
      super(message);
      this.failureCode = failureCode;
    }

    public String failureCode() {
      return failureCode;
    }
  }
}
