package com.yippilo.studio.domain.content;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A generated script with derived counts and approval state (FR-CONT-008..010). Immutable version
 * snapshots are stored separately in {@link ScriptVersion}; the body here is the working copy.
 */
public record Script(
    UUID id,
    UUID workspaceId,
    UUID seriesId,
    UUID topicId,
    String title,
    String body,
    int version,
    ScriptStatus status,
    int wordCount,
    int estimatedDurationSeconds,
    Map<String, Object> platformMetadata,
    Instant createdAt,
    Instant updatedAt) {

  public Script {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(seriesId, "seriesId");
    Objects.requireNonNull(topicId, "topicId");
    if (title == null || title.isBlank() || title.trim().length() > 240) {
      throw new IllegalArgumentException("title must be 1..240 characters");
    }
    title = title.trim();
    if (body == null || body.isBlank()) {
      throw new IllegalArgumentException("body must not be blank");
    }
    if (version < 1) {
      throw new IllegalArgumentException("version must be >= 1");
    }
    Objects.requireNonNull(status, "status");
    if (wordCount < 0 || estimatedDurationSeconds < 0) {
      throw new IllegalArgumentException("word counts must be >= 0");
    }
    platformMetadata =
        platformMetadata == null
            ? Map.of()
            : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(platformMetadata));
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public Script withBody(
      String newBody,
      int newWordCount,
      int newEstimatedDurationSeconds,
      ScriptStatus newStatus,
      Instant now) {
    return new Script(
        id,
        workspaceId,
        seriesId,
        topicId,
        title,
        newBody,
        version,
        newStatus,
        newWordCount,
        newEstimatedDurationSeconds,
        platformMetadata,
        createdAt,
        now);
  }

  public Script withVersion(int newVersion, Instant now) {
    return new Script(
        id,
        workspaceId,
        seriesId,
        topicId,
        title,
        body,
        newVersion,
        status,
        wordCount,
        estimatedDurationSeconds,
        platformMetadata,
        createdAt,
        now);
  }

  public Script withStatus(ScriptStatus newStatus, Instant now) {
    return new Script(
        id,
        workspaceId,
        seriesId,
        topicId,
        title,
        body,
        version,
        newStatus,
        wordCount,
        estimatedDurationSeconds,
        platformMetadata,
        createdAt,
        now);
  }

  public Script withPlatformMetadata(Map<String, Object> metadata, Instant now) {
    return new Script(
        id,
        workspaceId,
        seriesId,
        topicId,
        title,
        body,
        version,
        status,
        wordCount,
        estimatedDurationSeconds,
        metadata,
        createdAt,
        now);
  }
}
