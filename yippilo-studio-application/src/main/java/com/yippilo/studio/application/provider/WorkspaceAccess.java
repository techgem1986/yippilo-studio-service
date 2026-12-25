package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.util.UUID;

/** Shared workspace authorisation checks for provider-hub use cases. */
final class WorkspaceAccess {

  private WorkspaceAccess() {}

  static WorkspaceView requireMember(
      WorkspaceService workspaceService, UUID workspaceId, UUID userId) {
    return workspaceService.get(workspaceId, userId);
  }

  static WorkspaceView requireAdmin(
      WorkspaceService workspaceService, UUID workspaceId, UUID userId) {
    WorkspaceView view = workspaceService.get(workspaceId, userId);
    if (view.role() != UserRole.ADMIN) {
      throw ApplicationException.forbidden(
          "ADMIN_ROLE_REQUIRED", "Workspace administrator role is required.");
    }
    return view;
  }
}
