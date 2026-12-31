package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import com.yippilo.studio.domain.social.MediaDeliveryMode;
import java.time.Instant;
import java.util.Optional;

/** Persistence port for the platform media-delivery configuration (SRS §3.2). */
public interface MediaDeliveryConfigRepository {

  Optional<MediaDeliveryConfig> find();

  /** Inserts or updates the singleton config row; returns the stored row. */
  MediaDeliveryConfig upsert(MediaDeliveryConfig config);

  default MediaDeliveryConfig getOrDefault() {
    return find()
        .orElseGet(() ->
            new MediaDeliveryConfig(
                MediaDeliveryMode.TEMPORARY_SIGNED_HOSTING, null, 900, null, Instant.EPOCH));
  }
}
