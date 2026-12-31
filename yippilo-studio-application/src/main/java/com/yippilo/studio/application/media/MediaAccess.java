package com.yippilo.studio.application.media;

import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.domain.media.MediaAsset;
import java.util.UUID;

/** Shared user authorisation checks for media use cases. */
final class MediaAccess {

  private MediaAccess() {}

  static void requireOwner(UUID ownerUserId, UUID actorUserId) {
    OwnerGuard.requireOwner(ownerUserId, actorUserId);
  }

  /** Loads a user-scoped asset; assets from another user answer 404 (no existence leak). */
  static MediaAsset requireAsset(MediaAssetRepository assetRepository, UUID userId, UUID assetId) {
    return assetRepository
        .findById(assetId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(
            () -> ApplicationException.notFound("MEDIA_ASSET_NOT_FOUND", "Media asset not found."));
  }
}
