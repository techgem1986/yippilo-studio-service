package com.yippilo.studio.domain.workspace;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Project belongs to one workspace and scopes content series (FR-WS-002). */
public record Project(UUID id, UUID workspaceId, String name, Instant createdAt) {

  public Project {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    if (name == null || name.isBlank() || name.length() > 160) {
      throw new IllegalArgumentException("name must be 1..160 characters");
    }
    name = name.trim();
    Objects.requireNonNull(createdAt, "createdAt");
  }

  public Project rename(String newName) {
    return new Project(id, workspaceId, newName, createdAt);
  }
}
