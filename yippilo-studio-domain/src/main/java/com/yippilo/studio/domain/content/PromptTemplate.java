package com.yippilo.studio.domain.content;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** A workspace prompt template pointing at its active immutable version (FR-CONT-011). */
public record PromptTemplate(
    UUID id,
    UUID workspaceId,
    String templateKey,
    PromptKind kind,
    int activeVersion,
    Instant createdAt,
    Instant updatedAt) {

  public static final Pattern KEY_PATTERN = Pattern.compile("^[a-z0-9_\\-]{2,80}$");

  public PromptTemplate {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    if (templateKey == null || !KEY_PATTERN.matcher(templateKey).matches()) {
      throw new IllegalArgumentException("templateKey must match ^[a-z0-9_\\-]{2,80}$");
    }
    Objects.requireNonNull(kind, "kind");
    if (activeVersion < 1) {
      throw new IllegalArgumentException("activeVersion must be >= 1");
    }
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public PromptTemplate withActiveVersion(int newActiveVersion, Instant now) {
    return new PromptTemplate(id, workspaceId, templateKey, kind, newActiveVersion, createdAt, now);
  }
}
