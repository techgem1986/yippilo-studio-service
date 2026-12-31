package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import java.time.Instant;

/**
 * Media-delivery port (SRS §3.2, T052): produces an expiring, publicly reachable media URL for a
 * rendered video before a publishing provider uploads it. Implementations validate reachability
 * (HTTP HEAD/GET) and never expose storage credentials in the URL. Access expires after the
 * configured TTL and is revoked when the delivery mode supports revocation.
 */
public interface MediaDeliveryPort {

  /** Delivers the rendered object as an expiring URL for the given config. */
  DeliveredMedia deliver(MediaDeliveryConfig config, String objectKey, String contentType);

  /**
   * Delivers an expiring URL that this service itself can fetch (same-network storage endpoint),
   * for providers whose upload is carried out by the service (the bytes are pushed to the
   * provider's upload endpoint) instead of the provider fetching a public URL.
   */
  DeliveredMedia deliverInternal(MediaDeliveryConfig config, String objectKey, String contentType);

  /** Validates that a produced URL is publicly reachable (200/206, video content type). */
  Reachability checkReachable(String url);

  /** Revokes temporary access after publishing completes (best effort). */
  void revoke(DeliveredMedia media);

  /** Expiring media URL handed to a provider. */
  record DeliveredMedia(
      String url, String mode, Instant expiresAt, String revokeToken, String objectKey) {}

  /** Reachability result with status and detail. */
  record Reachability(boolean reachable, int httpStatus, String detail) {}

  /** Raised when media delivery cannot produce or validate a usable URL. */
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
