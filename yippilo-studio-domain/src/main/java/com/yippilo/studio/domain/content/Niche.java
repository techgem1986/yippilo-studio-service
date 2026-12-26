package com.yippilo.studio.domain.content;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Workspace-scoped custom niche (FR-CONT-002). */
public record Niche(UUID id, UUID workspaceId, String name, String description, Instant createdAt) {

  public Niche {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    if (name == null || name.isBlank() || name.trim().length() > 120) {
      throw new IllegalArgumentException("name must be 1..120 characters");
    }
    name = name.trim();
    if (description != null) {
      description = description.trim();
      if (description.isEmpty()) {
        description = null;
      } else if (description.length() > 2000) {
        throw new IllegalArgumentException("description must be at most 2000 characters");
      }
    }
    Objects.requireNonNull(createdAt, "createdAt");
  }
}
