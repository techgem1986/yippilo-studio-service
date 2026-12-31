package com.yippilo.studio.application.video;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoScene;
import java.util.UUID;

/** Shared user authorisation and ownership lookups for video use cases. */
final class VideoAccess {

  private VideoAccess() {}

  static void requireOwner(UUID ownerUserId, UUID actorUserId) {
    OwnerGuard.requireOwner(ownerUserId, actorUserId);
  }

  /** Loads a user-scoped project; projects from another user answer 404. */
  static VideoProject requireProject(
      VideoProjectRepository repository, UUID userId, UUID projectId) {
    return repository
        .findById(projectId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() ->
            ApplicationException.notFound("VIDEO_PROJECT_NOT_FOUND", "Video project not found."));
  }

  /** Loads a render attempt scoped to a project; other projects/users answer 404. */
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
