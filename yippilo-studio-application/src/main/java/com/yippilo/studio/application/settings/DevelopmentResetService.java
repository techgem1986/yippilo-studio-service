package com.yippilo.studio.application.settings;

import com.yippilo.studio.application.settings.port.DevelopmentResetPort;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.util.UUID;

/**
 * Development-only seeded-data reset (T072). Disabled unless the running profile is a development
 * or test profile; when disabled the endpoint answers 404 so the capability never exists in a
 * production-like deployment.
 */
public final class DevelopmentResetService {

  private final DevelopmentResetPort resetPort;
  private final WorkspaceService workspaceService;
  private final boolean enabled;

  public DevelopmentResetService(
      DevelopmentResetPort resetPort, WorkspaceService workspaceService, boolean enabled) {
    this.resetPort = resetPort;
    this.workspaceService = workspaceService;
    this.enabled = enabled;
  }

  public boolean enabled() {
    return enabled;
  }

  /** Resets workspace content (ADMIN only). */
  public DevelopmentResetPort.ResetSummary reset(UUID actorUserId, UUID workspaceId) {
    if (!enabled) {
      throw ApplicationException.notFound(
          "RESET_NOT_AVAILABLE", "Seeded-data reset is only available in development profiles.");
    }
    WorkspaceView view = workspaceService.get(workspaceId, actorUserId);
    if (view.role() != UserRole.ADMIN) {
      throw ApplicationException.forbidden(
          "ADMIN_ROLE_REQUIRED", "Workspace administrator role is required.");
    }
    return resetPort.resetWorkspace(workspaceId);
  }
}
