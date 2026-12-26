package com.yippilo.studio.application.video;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoScene;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.util.UUID;

/** Shared workspace authorisation and ownership lookups for video use cases. */
final class VideoAccess {

  private VideoAccess() {}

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

  /** Loads a workspace-scoped project; projects from another workspace answer 404. */
  static VideoProject requireProject(
      VideoProjectRepository repository, UUID workspaceId, UUID projectId) {
    return repository
        .findById(projectId)
        .filter(candidate -> candidate.workspaceId().equals(workspaceId))
        .orElseThrow(() ->
            ApplicationException.notFound("VIDEO_PROJECT_NOT_FOUND", "Video project not found."));
  }

  /** Loads a render attempt scoped to a project; other projects/workspaces answer 404. */
  static VideoRender requireRender(
      com.yippilo.studio.application.video.port.VideoRenderRepository repository,
      UUID projectId,
      UUID renderId) {
    return repository
        .findById(renderId)
        .filter(candidate -> candidate.projectId().equals(projectId))
        .orElseThrow(() -> ApplicationException.notFound("RENDER_NOT_FOUND", "Render not found."));
  }

  static VideoScene requireScene(
      com.yippilo.studio.application.video.port.VideoSceneRepository repository,
      UUID projectId,
      UUID sceneId) {
    return repository
        .findById(sceneId)
        .filter(candidate -> candidate.projectId().equals(projectId))
        .orElseThrow(() -> ApplicationException.notFound("SCENE_NOT_FOUND", "Scene not found."));
  }
}
