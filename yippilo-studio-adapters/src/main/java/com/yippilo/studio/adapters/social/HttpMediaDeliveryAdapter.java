package com.yippilo.studio.adapters.social;

import com.yippilo.studio.application.media.port.ObjectStorageException;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.social.MediaRelayService;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import com.yippilo.studio.domain.social.MediaDeliveryMode;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Media-delivery adapter (SRS §3.2, T052/T053). {@code TEMPORARY_SIGNED_HOSTING} issues a
 * short-lived presigned object-storage URL (signed for the configured public endpoint); {@code
 * DIRECT_PUBLIC_HTTPS} maps the object key under a configured public HTTPS base URL with a signed
 * query (best effort, using the storage presigner when available); {@code HOSTED_RELAY} is not
 * configured in the local build and fails explicitly. Every produced URL runs through a
 * reachability probe (HTTP GET with a range header) before publishing uses it.
 */
public class HttpMediaDeliveryAdapter implements MediaDeliveryPort {

  /** Public endpoint backing the presigned URLs, and relay configuration when supported. */
  public record Settings(String relayBaseUrl) {}

  private final ObjectStoragePort storage;
  private final SocialHttpTransport transport;
  private final Settings settings;
  private final MediaRelayService relay;

  public HttpMediaDeliveryAdapter(
      ObjectStoragePort storage, SocialHttpTransport transport, Settings settings) {
    this(storage, transport, settings, null);
  }

  public HttpMediaDeliveryAdapter(
      ObjectStoragePort storage,
      SocialHttpTransport transport,
      Settings settings,
      MediaRelayService relay) {
    this.storage = storage;
    this.transport = transport;
    this.settings = settings;
    this.relay = relay;
  }

  @Override
  public DeliveredMedia deliver(MediaDeliveryConfig config, String objectKey, String contentType) {
    if (config.mode() == MediaDeliveryMode.HOSTED_RELAY) {
      if (settings.relayBaseUrl() == null || settings.relayBaseUrl().isBlank()) {
        throw new MediaDeliveryException(
            "MEDIA_DELIVERY_NOT_CONFIGURED",
            "HOSTED_RELAY media delivery requires a configured relay base URL.");
      }
      if (relay == null) {
        throw new MediaDeliveryException(
            "MEDIA_DELIVERY_NOT_CONFIGURED",
            "HOSTED_RELAY media delivery requires the studio media relay, which is not enabled.");
      }
      Duration ttl = Duration.ofSeconds(config.signedUrlTtlSeconds());
      String url = stripSlash(settings.relayBaseUrl()) + relay.signedPath(objectKey, ttl);
      return new DeliveredMedia(
          url, config.mode().name(), Instant.now().plus(ttl), null, objectKey);
    }
    if (config.mode() == MediaDeliveryMode.DIRECT_PUBLIC_HTTPS) {
      if (config.publicBaseUrl() == null) {
        throw new MediaDeliveryException(
            "MEDIA_DELIVERY_NOT_CONFIGURED",
            "DIRECT_PUBLIC_HTTPS media delivery requires a public HTTPS base URL.");
      }
      // Direct public HTTPS: the object is publicly readable under the configured base URL; an
      // expiring signed URL is still produced so publishing links expire.
      return signed(objectKey, config);
    }
    return signed(objectKey, config);
  }

  private DeliveredMedia signed(String objectKey, MediaDeliveryConfig config) {
    return signed(objectKey, config, false);
  }

  @Override
  public DeliveredMedia deliverInternal(
      MediaDeliveryConfig config, String objectKey, String contentType) {
    // Signed against the storage endpoint this service talks to, so the service can read the object
    // even when the browser-facing endpoint is a loopback/local address.
    return signed(objectKey, config, true);
  }

  private DeliveredMedia signed(String objectKey, MediaDeliveryConfig config, boolean internal) {
    try {
      Duration ttl = Duration.ofSeconds(config.signedUrlTtlSeconds());
      URI url =
          internal
              ? storage.presignedInternalGetUrl(objectKey, ttl)
              : storage.presignedGetUrl(objectKey, ttl);
      return new DeliveredMedia(
          url.toString(),
          internal ? "INTERNAL_SIGNED" : config.mode().name(),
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
    // Presigned URLs expire on their own; there is no remote revocation call for object storage.
  }

  private static String stripSlash(String value) {
    String trimmed = value.trim();
    while (trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    return trimmed;
  }
}
