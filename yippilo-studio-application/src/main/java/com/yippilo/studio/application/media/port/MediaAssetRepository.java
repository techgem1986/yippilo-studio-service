package com.yippilo.studio.application.media.port;

import com.yippilo.studio.domain.media.MediaAsset;
import com.yippilo.studio.domain.media.MediaAssetVersion;
import com.yippilo.studio.domain.media.MediaKind;
import com.yippilo.studio.domain.shared.PageResult;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for media asset metadata and immutable versions (FR-MEDIA-001..011). */
public interface MediaAssetRepository {

  void insert(MediaAsset asset);

  void update(MediaAsset asset);

  Optional<MediaAsset> findById(UUID id);

  /** Loads the asset with a row lock for serialised version allocation. */
  Optional<MediaAsset> findByIdForUpdate(UUID id);

  /**
   * Lists workspace-scoped assets, newest first. Every filter is optional: kind, series, script and
   * a case-insensitive search across label/prompt.
   */
  PageResult<MediaAsset> listByWorkspace(
      UUID workspaceId,
      MediaKind kind,
      UUID seriesId,
      UUID scriptId,
      String query,
      int page,
      int size);

  boolean deleteById(UUID id);

  void insertVersion(MediaAssetVersion version);

  List<MediaAssetVersion> listVersions(UUID assetId);

  Optional<MediaAssetVersion> findVersion(UUID assetId, int version);
}
