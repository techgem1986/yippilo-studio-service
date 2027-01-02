package com.yippilo.studio.application.social;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Media delivery for publishing (SRS §3.2, T052). YouTube uploads are pushed by this service, which
 * reads the render from internal storage. Facebook ({@code file_url}) and Instagram ({@code
 * video_url}) download the video themselves, so it is staged in Firebase Storage for them.
 */
public final class MediaDeliveryService {

  private static final Duration URL_TTL = Duration.ofHours(1);
  // Staged copies outliving their URL are useless; they only remain after a crash or slow fetch.
  private static final Duration STALE_AFTER = Duration.ofHours(2);
  private static final Duration PURGE_INTERVAL = Duration.ofHours(1);

  private final MediaDeliveryPort deliveryPort;
  private final Clock clock;
  private volatile Instant nextPurge = Instant.MIN;

  public MediaDeliveryService(MediaDeliveryPort deliveryPort, Clock clock) {
    this.deliveryPort = deliveryPort;
    this.clock = clock;
  }

  /** Delivers a URL for the rendered object and checks it can be fetched before uploading. */
  public MediaDeliveryPort.DeliveredMedia deliverReachable(
      String objectKey, String contentType, SocialPlatform platform) {
    MediaDeliveryPort.DeliveredMedia media;
    try {
      media =
          platform == SocialPlatform.YOUTUBE
              ? deliveryPort.deliverInternal(objectKey, contentType, URL_TTL)
              : deliveryPort.stage(objectKey, contentType, URL_TTL);
    } catch (MediaDeliveryPort.MediaDeliveryException exception) {
      throw ApplicationException.serviceUnavailable(
          exception.failureCode(), exception.getMessage());
    }
    MediaDeliveryPort.Reachability reachability = deliveryPort.checkReachable(media.url());
    if (!reachability.reachable()) {
      deliveryPort.revoke(media);
      throw ApplicationException.serviceUnavailable(
          "MEDIA_NOT_FETCHABLE",
          "The rendered video could not be fetched for upload (" + reachability.detail() + ").");
    }
    return media;
  }

  /** Deletes the staged copy once the platform no longer needs it. */
  public void revoke(MediaDeliveryPort.DeliveredMedia media) {
    if (media != null) {
      deliveryPort.revoke(media);
    }
  }

  /** Removes leftover staged copies, at most once an hour. */
  public void purgeStale() {
    Instant now = clock.instant();
    if (now.isBefore(nextPurge)) {
      return;
    }
    nextPurge = now.plus(PURGE_INTERVAL);
    deliveryPort.purgeStaged(now.minus(STALE_AFTER));
  }
}
