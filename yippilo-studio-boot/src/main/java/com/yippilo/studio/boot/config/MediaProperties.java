package com.yippilo.studio.boot.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Media library policy: upload size ceiling, signed download TTL and stale job recovery. */
@ConfigurationProperties(prefix = "yippilo.media")
public class MediaProperties {

  /** Maximum accepted upload size in bytes (default 512 MB, matching the multipart limit). */
  private long maxUploadBytes = 512L * 1024 * 1024;

  /** Lifetime of presigned object download URLs. */
  private Duration signedUrlTtl = Duration.ofMinutes(5);

  /** RUNNING jobs older than this are recovered as FAILED (JOB_ABANDONED) at startup. */
  private Duration staleJobThreshold = Duration.ofHours(1);

  public long getMaxUploadBytes() {
    return maxUploadBytes;
  }

  public void setMaxUploadBytes(long maxUploadBytes) {
    this.maxUploadBytes = maxUploadBytes;
  }

  public Duration getSignedUrlTtl() {
    return signedUrlTtl;
  }

  public void setSignedUrlTtl(Duration signedUrlTtl) {
    this.signedUrlTtl = signedUrlTtl;
  }

  public Duration getStaleJobThreshold() {
    return staleJobThreshold;
  }

  public void setStaleJobThreshold(Duration staleJobThreshold) {
    this.staleJobThreshold = staleJobThreshold;
  }
}
