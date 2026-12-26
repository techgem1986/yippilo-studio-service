package com.yippilo.studio.domain.content;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** An immutable prompt template version (FR-CONT-011). */
public record PromptTemplateVersion(
    UUID id, UUID templateId, int version, String content, UUID createdBy, Instant createdAt) {

  public PromptTemplateVersion {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(templateId, "templateId");
    if (version < 1) {
      throw new IllegalArgumentException("version must be >= 1");
    }
    if (content == null || content.isBlank() || content.length() > 20000) {
      throw new IllegalArgumentException("content must be 1..20000 characters");
    }
    Objects.requireNonNull(createdAt, "createdAt");
  }
}
