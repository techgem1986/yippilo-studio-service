package com.yippilo.studio.domain.social;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Engagement snapshot captured from a publishing provider (FR-SOC-014). */
public record EngagementSnapshot(
    UUID id,
    UUID workspaceId,
    UUID jobId,
    SocialPlatform platform,
    Long views,
    java.math.BigDecimal watchMinutes,
    Long likes,
    Long comments,
    Long shares,
    Instant capturedAt) {

  public EngagementSnapshot {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(platform, "platform");
    Objects.requireNonNull(capturedAt, "capturedAt");
  }
}
