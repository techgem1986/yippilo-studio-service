package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import com.yippilo.studio.domain.social.MediaDeliveryMode;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for workspace media-delivery configuration (SRS §3.2). */
public interface MediaDeliveryConfigRepository {

  Optional<MediaDeliveryConfig> findByWorkspace(UUID workspaceId);

  /** Inserts or updates the config row; returns the stored row. */
  MediaDeliveryConfig upsert(MediaDeliveryConfig config);

  default MediaDeliveryConfig getOrDefault(UUID workspaceId) {
    return findByWorkspace(workspaceId)
        .orElseGet(() ->
            new MediaDeliveryConfig(
                workspaceId,
                MediaDeliveryMode.TEMPORARY_SIGNED_HOSTING,
                null,
                900,
                null,
                Instant.EPOCH));
  }
}
