package com.yippilo.studio.domain.notification;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Persisted user notification for terminal failures and automation pauses (FR-AUTO-012). */
public record Notification(
    UUID id,
    UUID userId,
    NotificationLevel level,
    String title,
    String body,
    boolean read,
    Instant createdAt) {

  public Notification {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(level, "level");
    if (title == null || title.isBlank()) {
      throw new IllegalArgumentException("title is required");
    }
    if (title.length() > 200) {
      throw new IllegalArgumentException("title must be at most 200 characters");
    }
    body = body == null ? "" : body.trim();
    Objects.requireNonNull(createdAt, "createdAt");
  }
}
