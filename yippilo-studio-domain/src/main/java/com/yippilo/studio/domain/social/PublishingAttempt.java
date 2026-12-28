package com.yippilo.studio.domain.social;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One publishing attempt with its outcome and optional external post id (FR-SOC-012/015). */
public record PublishingAttempt(
    UUID id,
    UUID jobId,
    int attemptNumber,
    String status,
    String externalPostId,
    String detail,
    Instant startedAt,
    Instant finishedAt) {

  public PublishingAttempt {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(jobId, "jobId");
    if (attemptNumber < 1) {
      throw new IllegalArgumentException("attemptNumber must be >= 1");
    }
    status = status == null || status.isBlank() ? "STARTED" : status.trim();
    Objects.requireNonNull(startedAt, "startedAt");
  }
}
