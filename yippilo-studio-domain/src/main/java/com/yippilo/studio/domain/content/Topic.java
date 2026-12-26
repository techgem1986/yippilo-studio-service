package com.yippilo.studio.domain.content;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A generated topic idea for a series (FR-CONT-006/007). Titles are unique per series. */
public record Topic(
    UUID id,
    UUID workspaceId,
    UUID seriesId,
    String title,
    String angle,
    int score,
    TopicStatus status,
    Instant createdAt) {

  public Topic {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(seriesId, "seriesId");
    if (title == null || title.isBlank() || title.trim().length() > 240) {
      throw new IllegalArgumentException("title must be 1..240 characters");
    }
    title = title.trim();
    angle = angle == null ? "" : angle.trim();
    if (angle.length() > 200) {
      throw new IllegalArgumentException("angle must be at most 200 characters");
    }
    if (score < 0 || score > 100) {
      throw new IllegalArgumentException("score must be between 0 and 100");
    }
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(createdAt, "createdAt");
  }

  public Topic withStatus(TopicStatus newStatus) {
    return new Topic(id, workspaceId, seriesId, title, angle, score, newStatus, createdAt);
  }
}
