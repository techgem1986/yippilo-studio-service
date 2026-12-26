package com.yippilo.studio.application.content;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.util.UUID;

/** Shared workspace authorisation checks for content use cases. */
final class ContentAccess {

  private ContentAccess() {}

  static WorkspaceView requireMember(
      WorkspaceService workspaceService, UUID workspaceId, UUID actorUserId) {
    return workspaceService.get(workspaceId, actorUserId);
  }

  static WorkspaceView requireAdmin(
      WorkspaceService workspaceService, UUID workspaceId, UUID actorUserId) {
    WorkspaceView view = workspaceService.get(workspaceId, actorUserId);
    if (view.role() != UserRole.ADMIN) {
      throw ApplicationException.forbidden(
          "ADMIN_ROLE_REQUIRED", "Workspace administrator role is required.");
    }
    return view;
  }
}
