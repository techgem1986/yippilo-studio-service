package com.yippilo.studio.domain.identity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Single-use, expiring token for email verification or password recovery. */
public record EmailToken(
    UUID id,
    UUID userId,
    EmailTokenPurpose purpose,
    String tokenHash,
    Instant expiresAt,
    Instant consumedAt,
    Instant createdAt) {

  public EmailToken {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(purpose, "purpose");
    if (tokenHash == null || tokenHash.isBlank()) {
      throw new IllegalArgumentException("tokenHash must not be blank");
    }
    Objects.requireNonNull(expiresAt, "expiresAt");
    Objects.requireNonNull(createdAt, "createdAt");
  }

  public boolean isUsable(Instant now) {
    return consumedAt == null && expiresAt.isAfter(now);
  }
}
