package com.yippilo.studio.boot.config;

import com.yippilo.studio.adapters.provider.CloudflareWorkersAiThrottle;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cloudflare Workers AI pacing and capacity-retry policy (FR-AI-014). The defaults stay below the
 * provider's documented rate limits (300 text requests/min, 720 text-to-image requests/min per
 * account) and give image generations their own spacing, because bursts are rejected with error
 * 3040 "Out of capacity" long before the raw per-minute allowance is reached.
 */
@ConfigurationProperties(prefix = "yippilo.providers.cloudflare")
public class CloudflareThrottleProperties {

  /** Paced request budget per account for every Cloudflare Workers AI call, per rolling minute. */
  private int requestsPerMinute = CloudflareWorkersAiThrottle.DEFAULT_REQUESTS_PER_MINUTE;

  /** Paced request budget per account for image generations, per rolling minute. */
  private int imageRequestsPerMinute =
      CloudflareWorkersAiThrottle.DEFAULT_IMAGE_REQUESTS_PER_MINUTE;

  /** Minimum spacing between two image generations for the same account. */
  private Duration imageMinInterval = CloudflareWorkersAiThrottle.DEFAULT_IMAGE_MIN_INTERVAL;

  /** In-adapter retries for a transient "out of capacity" (3040) rejection. */
  private int capacityRetries = CloudflareWorkersAiThrottle.DEFAULT_CAPACITY_RETRIES;

  /** Base backoff between capacity retries; the nth retry waits {@code n × base}. */
  private Duration capacityBackoff = CloudflareWorkersAiThrottle.DEFAULT_CAPACITY_BACKOFF;

  public int getRequestsPerMinute() {
    return requestsPerMinute;
  }

  public void setRequestsPerMinute(int requestsPerMinute) {
    this.requestsPerMinute = requestsPerMinute;
  }

  public int getImageRequestsPerMinute() {
    return imageRequestsPerMinute;
  }

  public void setImageRequestsPerMinute(int imageRequestsPerMinute) {
    this.imageRequestsPerMinute = imageRequestsPerMinute;
  }

  public Duration getImageMinInterval() {
    return imageMinInterval;
  }

  public void setImageMinInterval(Duration imageMinInterval) {
    this.imageMinInterval = imageMinInterval;
  }

  public int getCapacityRetries() {
    return capacityRetries;
  }

  public void setCapacityRetries(int capacityRetries) {
    this.capacityRetries = capacityRetries;
  }

  public Duration getCapacityBackoff() {
    return capacityBackoff;
  }

  public void setCapacityBackoff(Duration capacityBackoff) {
    this.capacityBackoff = capacityBackoff;
  }
}
