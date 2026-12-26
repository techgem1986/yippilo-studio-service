package com.yippilo.studio.application.media;

import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.media.MediaAsset;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.util.UUID;

/** Shared workspace authorisation checks for media use cases. */
final class MediaAccess {

  private MediaAccess() {}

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

  /**
   * Loads a workspace-scoped asset; assets from another workspace answer 404 (no existence leak).
   */
  static MediaAsset requireAsset(
      MediaAssetRepository assetRepository, UUID workspaceId, UUID assetId) {
    return assetRepository
        .findById(assetId)
        .filter(candidate -> candidate.workspaceId().equals(workspaceId))
        .orElseThrow(
            () -> ApplicationException.notFound("MEDIA_ASSET_NOT_FOUND", "Media asset not found."));
  }
}
