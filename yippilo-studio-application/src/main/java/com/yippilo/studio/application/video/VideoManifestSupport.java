package com.yippilo.studio.application.video;

import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.media.MediaAsset;
import com.yippilo.studio.domain.media.MediaKind;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoScene;
import com.yippilo.studio.domain.video.VisualType;
import java.util.List;
import java.util.UUID;

/** Shared manifest and asset validation rules for video projects, renders and retries. */
final class VideoManifestSupport {

  private VideoManifestSupport() {}

  /** Resolves a workspace-scoped asset; assets from another workspace answer 404. */
  static MediaAsset requireWorkspaceAsset(
      MediaAssetRepository assetRepository, UUID workspaceId, UUID assetId) {
    if (assetId == null) {
      throw ApplicationException.validation(
          "SCENE_ASSET_REQUIRED", "Every scene needs an owned visual asset before rendering.");
    }
    return assetRepository
        .findById(assetId)
        .filter(candidate -> candidate.workspaceId().equals(workspaceId))
        .orElseThrow(() ->
            ApplicationException.notFound(
                "MEDIA_ASSET_NOT_FOUND", "Media asset not found in this workspace."));
  }

  /** Maps a visual media asset kind to the scene visual type. */
  static VisualType visualTypeFor(MediaAsset asset) {
    return switch (asset.kind()) {
      case IMAGE -> VisualType.IMAGE;
      case VIDEO_CLIP -> VisualType.VIDEO;
      default ->
          throw ApplicationException.validation(
              "SCENE_ASSET_KIND_MISMATCH",
              "Scene visuals must use an IMAGE or VIDEO_CLIP asset; got " + asset.kind() + ".");
    };
  }

  static void requireVisualAsset(MediaAsset asset, VisualType expected) {
    VisualType actual = visualTypeFor(asset);
    if (actual != expected) {
      throw ApplicationException.validation(
          "SCENE_ASSET_KIND_MISMATCH",
          "A "
              + expected
              + " scene requires a "
              + (expected == VisualType.IMAGE ? "IMAGE" : "VIDEO_CLIP")
              + " asset.");
    }
  }

  static MediaAsset requireTrackAsset(
      MediaAssetRepository assetRepository,
      UUID workspaceId,
      UUID assetId,
      String field,
      List<MediaKind> allowedKinds) {
    MediaAsset asset = requireWorkspaceAsset(assetRepository, workspaceId, assetId);
    if (!allowedKinds.contains(asset.kind())) {
      throw ApplicationException.validation(
          "INVALID_AUDIO_TRACK",
          field + " must reference a compatible audio asset; got " + asset.kind() + ".");
    }
    return asset;
  }

  /** Render-time validation: every scene resolves to an owned asset of the right kind. */
  static void requireRenderable(
      MediaAssetRepository assetRepository, VideoProject project, List<VideoScene> scenes) {
    if (scenes.isEmpty()) {
      throw ApplicationException.validation(
          "TIMELINE_REQUIRES_SCENE", "Add at least one scene before rendering.");
    }
    for (VideoScene scene : scenes) {
      MediaAsset asset =
          requireWorkspaceAsset(assetRepository, project.workspaceId(), scene.assetId());
      requireVisualAsset(asset, scene.visualType());
    }
    if (project.musicTrackId() != null) {
      requireTrackAsset(
          assetRepository,
          project.workspaceId(),
          project.musicTrackId(),
          "musicTrackId",
          List.of(MediaKind.MUSIC, MediaKind.AUDIO));
    }
    if (project.narrationTrackId() != null) {
      requireTrackAsset(
          assetRepository,
          project.workspaceId(),
          project.narrationTrackId(),
          "narrationTrackId",
          List.of(MediaKind.AUDIO));
    }
  }
}
