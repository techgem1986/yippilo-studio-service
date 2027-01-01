package com.yippilo.studio.domain.video;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A named creator's decision to publish a render the quality gate held (P3.3, REQ-VQ-09).
 *
 * <p>The override is bound to one render attempt and keeps the blocking codes it overrode: the
 * record says a human chose to publish anyway, it never rewrites a failed check as a pass. A
 * re-render produces a new render id, so an override can never authorize a newer output.
 */
public record QualityOverride(
    UUID id,
    UUID userId,
    UUID videoProjectId,
    UUID renderId,
    String reportCheckVersion,
    String blockingCodes,
    String reason,
    UUID createdBy,
    Instant createdAt) {

  public static final int MAX_REASON_LENGTH = 500;

  public QualityOverride {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(videoProjectId, "videoProjectId");
    Objects.requireNonNull(renderId, "renderId");
    Objects.requireNonNull(createdAt, "createdAt");
    reportCheckVersion = reportCheckVersion == null ? "" : reportCheckVersion.trim();
    blockingCodes = blockingCodes == null ? "" : blockingCodes.trim();
    reason = reason == null ? "" : reason.trim();
    if (reason.isEmpty()) {
      throw new IllegalArgumentException("an override needs a reason");
    }
    if (reason.length() > MAX_REASON_LENGTH) {
      throw new IllegalArgumentException(
          "the override reason must be at most " + MAX_REASON_LENGTH + " characters");
    }
  }
}
