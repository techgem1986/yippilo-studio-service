package com.yippilo.studio.domain.content;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable snapshot of a script body at a version number (FR-CONT-009). */
public record ScriptVersion(
    UUID id,
    UUID scriptId,
    int version,
    String note,
    String body,
    int wordCount,
    int estimatedDurationSeconds,
    Instant createdAt) {

  public ScriptVersion {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(scriptId, "scriptId");
    if (version < 1) {
      throw new IllegalArgumentException("version must be >= 1");
    }
    if (note == null || note.isBlank() || note.trim().length() > 200) {
      throw new IllegalArgumentException("note must be 1..200 characters");
    }
    note = note.trim();
    if (body == null) {
      throw new IllegalArgumentException("body is required");
    }
    if (wordCount < 0 || estimatedDurationSeconds < 0) {
      throw new IllegalArgumentException("word counts must be >= 0");
    }
    Objects.requireNonNull(createdAt, "createdAt");
  }
}
