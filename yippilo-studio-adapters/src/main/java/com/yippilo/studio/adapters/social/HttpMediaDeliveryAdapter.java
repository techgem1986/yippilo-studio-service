package com.yippilo.studio.adapters.social;

import com.yippilo.studio.application.media.port.ObjectStorageException;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.application.social.port.StagingBucketPort;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Media-delivery adapter (SRS §3.2, T052/T053): stages videos in Firebase Storage for platforms
 * that download them, presigns internal storage URLs for uploads this service performs, and probes
 * every URL (HTTP GET with a range header) before publishing uses it.
 */
public class HttpMediaDeliveryAdapter implements MediaDeliveryPort {

  private static final String STAGING_PREFIX = "publish-staging/";
  private static final Logger log = LoggerFactory.getLogger(HttpMediaDeliveryAdapter.class);

  private final ObjectStoragePort storage;
  private final SocialHttpTransport transport;
  private final StagingBucketPort stagingBucket;
  private final Supplier<Optional<StagingBucketPort.Access>> access;

  public HttpMediaDeliveryAdapter(
      ObjectStoragePort storage,
      SocialHttpTransport transport,
      StagingBucketPort stagingBucket,
      Supplier<Optional<StagingBucketPort.Access>> access) {
    this.storage = storage;
    this.transport = transport;
    this.stagingBucket = stagingBucket;
    this.access = access;
  }

  @Override
  public DeliveredMedia stage(String objectKey, String contentType, Duration ttl) {
    StagingBucketPort.Access bucket =
        access
            .get()
            .orElseThrow(() ->
                new MediaDeliveryException(
                    "FIREBASE_STORAGE_NOT_CONFIGURED",
                    "Set up Firebase Storage under Admin Settings before publishing to Instagram"
                        + " or Facebook."));
    String name = STAGING_PREFIX + UUID.randomUUID() + ".mp4";
    try (InputStream content = storage.openStream(objectKey)) {
      stagingBucket.upload(bucket, name, content, contentType);
      return new DeliveredMedia(
          stagingBucket.signedUrl(bucket, name, ttl).toString(),
          "FIREBASE_STAGING",
          Instant.now().plus(ttl),
          name,
          objectKey);
    } catch (IOException | RuntimeException exception) {
      log.warn("Could not stage {} in Firebase Storage", objectKey, exception);
      delete(bucket, name);
      throw new MediaDeliveryException(
          "FIREBASE_STAGING_FAILED", "The video could not be uploaded to Firebase Storage.");
    }
  }

  @Override
  public DeliveredMedia deliverInternal(String objectKey, String contentType, Duration ttl) {
    try {
      return new DeliveredMedia(
          storage.presignedInternalGetUrl(objectKey, ttl).toString(),
          "INTERNAL_SIGNED",
          Instant.now().plus(ttl),
          null,
          objectKey);
    } catch (ObjectStorageException exception) {
      throw new MediaDeliveryException(
          "MEDIA_DELIVERY_UNAVAILABLE", "Object storage could not presign a media URL.");
    }
  }

  @Override
  public Reachability checkReachable(String url) {
    if (url == null || url.isBlank()) {
      return new Reachability(false, 0, "empty URL");
    }
    URI uri;
    try {
      uri = URI.create(url);
    } catch (IllegalArgumentException exception) {
      return new Reachability(false, 0, "invalid URL");
    }
    String scheme =
        uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
    if (!scheme.equals("https") && !scheme.equals("http")) {
      return new Reachability(false, 0, "unsupported scheme");
    }
    try {
      SocialHttpTransport.Response response =
          transport.get(
              uri, Map.of("Accept", "video/*", "Range", "bytes=0-0"), Duration.ofSeconds(15));
      boolean reachable =
          (response.status() == 200 || response.status() == 206)
              && response.contentType() != null
              && response.contentType().toLowerCase(java.util.Locale.ROOT).startsWith("video/");
      return new Reachability(
          reachable,
          response.status(),
          reachable
              ? "media URL reachable (" + response.status() + ")"
              : "media URL returned HTTP "
                  + response.status()
                  + " content type "
                  + (response.contentType() == null ? "unknown" : response.contentType()));
    } catch (SocialHttpTransport.SocialHttpException exception) {
      return new Reachability(false, 0, exception.getMessage());
    }
  }

  @Override
  public void revoke(DeliveredMedia media) {
    if (media.revokeToken() != null) {
      access.get().ifPresent(bucket -> delete(bucket, media.revokeToken()));
    }
  }

  @Override
  public int purgeStaged(Instant cutoff) {
    try {
      return access
          .get()
          .map(bucket -> stagingBucket.deleteOlderThan(bucket, STAGING_PREFIX, cutoff))
          .orElse(0);
    } catch (RuntimeException exception) {
      log.warn("Could not purge old staged videos from Firebase Storage", exception);
      return 0;
    }
  }

  private void delete(StagingBucketPort.Access bucket, String name) {
    try {
      stagingBucket.delete(bucket, name);
    } catch (RuntimeException exception) {
      // The hourly purge retries leftovers.
      log.warn("Could not delete staged video {}", name, exception);
    }
  }
}
