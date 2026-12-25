package com.yippilo.studio.domain.workspace;

import com.yippilo.studio.domain.identity.UserRole;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record WorkspaceMember(
    UUID workspaceId, UUID userId, UserRole role, String status, Instant createdAt) {

  public WorkspaceMember {
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(role, "role");
    if (status == null || status.isBlank()) {
      status = "ACTIVE";
    }
    Objects.requireNonNull(createdAt, "createdAt");
  }

  public boolean isAdmin() {
    return role == UserRole.ADMIN;
  }
}
