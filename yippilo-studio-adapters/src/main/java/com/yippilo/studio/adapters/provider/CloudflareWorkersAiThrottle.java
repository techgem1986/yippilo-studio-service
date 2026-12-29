package com.yippilo.studio.adapters.provider;

import java.time.Duration;

/**
 * Pacing and capacity-retry policy for Cloudflare Workers AI (FR-AI-014).
 *
 * <p>Cloudflare documents 720 requests/minute for text-to-image and 300 requests/minute for text
 * generation per account; those ceilings are far above what its FLUX capacity tolerates in bursts,
 * and it answers with error code {@code 3040} "Out of capacity" (HTTP 429) instead. The defaults
 * stay well below the documented limits and space image generations out, and capacity rejections
 * are retried a couple of times with a short backoff before the failure is surfaced.
 */
public record CloudflareWorkersAiThrottle(
    int requestsPerMinute,
    int imageRequestsPerMinute,
    Duration imageMinInterval,
    int capacityRetries,
    Duration capacityBackoff) {

  public static final int DEFAULT_REQUESTS_PER_MINUTE = 120;
  public static final int DEFAULT_IMAGE_REQUESTS_PER_MINUTE = 20;
  public static final Duration DEFAULT_IMAGE_MIN_INTERVAL = Duration.ofSeconds(3);
  public static final int DEFAULT_CAPACITY_RETRIES = 2;
  public static final Duration DEFAULT_CAPACITY_BACKOFF = Duration.ofMillis(1500);

  public CloudflareWorkersAiThrottle {
    requestsPerMinute = Math.max(0, requestsPerMinute);
    imageRequestsPerMinute = Math.max(0, imageRequestsPerMinute);
    imageMinInterval = imageMinInterval == null ? Duration.ZERO : imageMinInterval;
    capacityRetries = Math.max(0, Math.min(5, capacityRetries));
    capacityBackoff =
        capacityBackoff == null || capacityBackoff.isNegative() ? Duration.ZERO : capacityBackoff;
  }

  public static CloudflareWorkersAiThrottle defaults() {
    return new CloudflareWorkersAiThrottle(
        DEFAULT_REQUESTS_PER_MINUTE,
        DEFAULT_IMAGE_REQUESTS_PER_MINUTE,
        DEFAULT_IMAGE_MIN_INTERVAL,
        DEFAULT_CAPACITY_RETRIES,
        DEFAULT_CAPACITY_BACKOFF);
  }

  /** No pacing and no retries — used by tests that exercise the adapter without delays. */
  public static CloudflareWorkersAiThrottle disabled() {
    return new CloudflareWorkersAiThrottle(0, 0, Duration.ZERO, 0, Duration.ZERO);
  }
}
