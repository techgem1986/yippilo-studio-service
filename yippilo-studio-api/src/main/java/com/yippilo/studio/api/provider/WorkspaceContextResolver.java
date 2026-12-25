package com.yippilo.studio.api.provider;

import com.yippilo.studio.api.identity.AuthController;
import com.yippilo.studio.api.identity.CurrentUser;
import com.yippilo.studio.application.identity.AuthenticatedUser;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Resolves the tenant scope for provider-hub operations. The workspace is never trusted from a
 * client field: the {@code X-Workspace-Id} header (sent by the SPA for the selected workspace) or
 * the session's active workspace is validated against the authenticated user's membership, falling
 * back to the user's first workspace. Non-members always receive 403.
 */
@Component
public class WorkspaceContextResolver {

  public static final String WORKSPACE_HEADER = "X-Workspace-Id";

  private final WorkspaceService workspaceService;

  public WorkspaceContextResolver(WorkspaceService workspaceService) {
    this.workspaceService = workspaceService;
  }

  /** Verified actor, workspace and membership role for the current request. */
  public record WorkspaceContext(UUID userId, UUID workspaceId, UserRole role) {

    public boolean isAdmin() {
      return role == UserRole.ADMIN;
    }
  }

  public WorkspaceContext resolve(Authentication authentication, HttpServletRequest request) {
    AuthenticatedUser principal = CurrentUser.require(authentication);
    UUID candidate = candidateWorkspace(request);
    if (candidate == null) {
      candidate = firstWorkspace(principal.userId());
    }
    WorkspaceView view = workspaceService.get(candidate, principal.userId());
    return new WorkspaceContext(principal.userId(), view.workspace().id(), view.role());
  }

  private UUID candidateWorkspace(HttpServletRequest request) {
    String header = request.getHeader(WORKSPACE_HEADER);
    if (header != null && !header.isBlank()) {
      return parseWorkspaceId(header, "X-Workspace-Id header");
    }
    HttpSession session = request.getSession(false);
    if (session != null) {
      Object value = session.getAttribute(AuthController.ACTIVE_WORKSPACE_ATTRIBUTE);
      if (value instanceof UUID workspaceId) {
        return workspaceId;
      }
    }
    return null;
  }

  private UUID firstWorkspace(UUID userId) {
    PageResult<WorkspaceView> page = workspaceService.listForUser(userId, 0, 1);
    if (page.items().isEmpty()) {
      throw ApplicationException.forbidden(
          "NO_WORKSPACE_AVAILABLE", "Create or join a workspace first.");
    }
    return page.items().get(0).workspace().id();
  }

  private static UUID parseWorkspaceId(String raw, String source) {
    try {
      return UUID.fromString(raw.trim());
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation(
          "INVALID_WORKSPACE_ID", "Invalid workspace id in " + source + ".");
    }
  }
}
