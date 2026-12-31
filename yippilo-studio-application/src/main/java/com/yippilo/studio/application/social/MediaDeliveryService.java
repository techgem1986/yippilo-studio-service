package com.yippilo.studio.application.social;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.MediaDeliveryConfigRepository;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import com.yippilo.studio.domain.social.MediaDeliveryMode;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Media-delivery configuration for publishing (SRS §3.2, T052): mode selection (direct public
 * HTTPS, temporary signed hosting or hosted relay), expiring media URL delivery and a reachability
 * probe that must pass before a provider upload begins.
 */
public final class MediaDeliveryService {

  /** Delivery config plus a readiness verdict for the UI. */
  public record DeliveryView(
      MediaDeliveryConfig config, boolean ready, boolean reachabilityVerified, String detail) {}

  private final MediaDeliveryConfigRepository configRepository;
  private final MediaDeliveryPort deliveryPort;
  private final AdminGuard adminGuard;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final Clock clock;

  public MediaDeliveryService(
      MediaDeliveryConfigRepository configRepository,
      MediaDeliveryPort deliveryPort,
      AdminGuard adminGuard,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock) {
    this.configRepository = configRepository;
    this.deliveryPort = deliveryPort;
    this.adminGuard = adminGuard;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.clock = clock;
  }

  public DeliveryView get(UUID actorUserId, UUID userId) {
    SocialAccess.requireOwner(userId, actorUserId);
    return view(configRepository.getOrDefault());
  }

  /** Revokes a temporary media URL (best effort); permanent modes are no-ops. */
  public void revoke(MediaDeliveryPort.DeliveredMedia media) {
    if (media == null) {
      return;
    }
    deliveryPort.revoke(media);
  }

  /** Updates the media-delivery configuration (user ADMIN, FR-SOC-002 readiness). */
  public DeliveryView update(
      UUID actorUserId,
      UUID userId,
      String mode,
      String publicBaseUrl,
      Integer signedUrlTtlSeconds) {
    adminGuard.requireAdmin(actorUserId);
    MediaDeliveryMode parsedMode =
        MediaDeliveryMode.parse(mode)
            .orElseThrow(() ->
                ApplicationException.validation(
                    "INVALID_MEDIA_DELIVERY_MODE",
                    "mode must be DIRECT_PUBLIC_HTTPS, TEMPORARY_SIGNED_HOSTING or"
                        + " HOSTED_RELAY."));
    MediaDeliveryConfig current = configRepository.getOrDefault();
    MediaDeliveryConfig next;
    try {
      next =
          new MediaDeliveryConfig(
              parsedMode,
              publicBaseUrl,
              signedUrlTtlSeconds == null ? current.signedUrlTtlSeconds() : signedUrlTtlSeconds,
              current.reachabilityVerifiedAt(),
              clock.instant());
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_MEDIA_DELIVERY", exception.getMessage());
    }
    return transactions.inTransaction(() -> {
      MediaDeliveryConfig stored = configRepository.upsert(next);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "MEDIA_DELIVERY_UPDATED",
              "media_delivery_config",
              userId.toString(),
              Map.of(
                  "mode", stored.mode().name(),
                  "publicBaseUrl", stored.publicBaseUrl() == null ? "" : stored.publicBaseUrl(),
                  "signedUrlTtlSeconds", stored.signedUrlTtlSeconds())));
      return view(stored);
    });
  }

  /**
   * Delivers an expiring media URL for a rendered object and validates the platform can obtain it.
   *
   * <p>Two delivery contracts exist: providers whose upload is carried out by this service push the
   * bytes themselves (YouTube: the worker downloads the object and PUTs it to the resumable upload
   * URL), so only the service has to reach the media URL — it is signed against the internal
   * storage endpoint, which keeps a local/loopback browser endpoint from blocking a publish.
   * Providers that fetch the video from a URL we hand them (Facebook {@code file_url}, Instagram
   * {@code video_url}) still need a publicly reachable URL and a configured public delivery mode.
   */
  public MediaDeliveryPort.DeliveredMedia deliverReachable(
      UUID userId, String objectKey, String contentType, SocialPlatform platform) {
    MediaDeliveryConfig config = configRepository.getOrDefault();
    boolean providerFetches = providerFetchesTheMedia(platform);
    MediaDeliveryPort.DeliveredMedia media;
    try {
      media =
          providerFetches
              ? deliveryPort.deliver(config, objectKey, contentType)
              : deliveryPort.deliverInternal(config, objectKey, contentType);
    } catch (MediaDeliveryPort.MediaDeliveryException exception) {
      throw ApplicationException.serviceUnavailable(
          exception.failureCode(), exception.getMessage());
    }
    MediaDeliveryPort.Reachability reachability = deliveryPort.checkReachable(media.url());
    if (reachability.reachable()) {
      return verified(config, media);
    }
    deliveryPort.revoke(media);
    if (providerFetches && config.mode() != MediaDeliveryMode.HOSTED_RELAY) {
      // The configured public URL is not reachable (the common local case: storage on a loopback
      // address). Fall back to the studio's own signed relay — it serves the video from the API's
      // public address, which is reachable whenever OAuth callbacks are.
      MediaDeliveryPort.DeliveredMedia relayed =
          relayDelivery(userId, config, objectKey, contentType).orElse(null);
      if (relayed != null) {
        if (deliveryPort.checkReachable(relayed.url()).reachable()) {
          return verified(config, relayed);
        }
        deliveryPort.revoke(relayed);
      }
    }
    String status = reachability.httpStatus() > 0 ? " HTTP " + reachability.httpStatus() : "";
    if (providerFetches) {
      throw ApplicationException.serviceUnavailable(
          "MEDIA_NOT_PUBLICLY_REACHABLE",
          platformName(platform)
              + " fetches the video from a public URL, but neither the configured media-delivery"
              + " URL nor the studio relay is publicly reachable ("
              + reachability.detail()
              + "). Configure the media-delivery mode before publishing: give the studio a public"
              + " https address (YIPPILO_OAUTH_CALLBACK_BASE_URL / YIPPILO_SOCIAL_RELAY_BASE_URL) so"
              + " the media relay can serve the video, or set STORAGE_PUBLIC_ENDPOINT to a publicly"
              + " reachable storage URL. YouTube needs neither — its upload is performed by this"
              + " studio."
              + status);
    }
    throw ApplicationException.serviceUnavailable(
        "MEDIA_NOT_FETCHABLE",
        "The rendered video could not be fetched for upload ("
            + reachability.detail()
            + "). Check that the object store is reachable from the service."
            + status);
  }

  /** Records the successful reachability check against the user's delivery config. */
  private MediaDeliveryPort.DeliveredMedia verified(
      MediaDeliveryConfig config, MediaDeliveryPort.DeliveredMedia media) {
    Instant now = clock.instant();
    configRepository.upsert(
        new MediaDeliveryConfig(
            config.mode(), config.publicBaseUrl(), config.signedUrlTtlSeconds(), now, now));
    return media;
  }

  /**
   * Delivers the object through the studio relay. Empty when the relay is not configured (no relay
   * base URL) or cannot serve the object — a failed fallback never masks the primary failure.
   */
  private Optional<MediaDeliveryPort.DeliveredMedia> relayDelivery(
      UUID userId, MediaDeliveryConfig config, String objectKey, String contentType) {
    MediaDeliveryConfig relay =
        new MediaDeliveryConfig(
            MediaDeliveryMode.HOSTED_RELAY,
            config.publicBaseUrl(),
            config.signedUrlTtlSeconds(),
            config.reachabilityVerifiedAt(),
            config.updatedAt());
    try {
      return Optional.of(deliveryPort.deliver(relay, objectKey, contentType));
    } catch (MediaDeliveryPort.MediaDeliveryException exception) {
      return Optional.empty();
    }
  }

  /** True when the platform downloads the video from the URL it is given (Meta's Graph API). */
  private static boolean providerFetchesTheMedia(SocialPlatform platform) {
    return platform != SocialPlatform.YOUTUBE;
  }

  private static String platformName(SocialPlatform platform) {
    return platform == null ? "The platform" : platform.name();
  }

  private DeliveryView view(MediaDeliveryConfig config) {
    boolean verified = config.reachabilityVerifiedAt() != null;
    boolean needsPublicUrl =
        config.mode() == MediaDeliveryMode.DIRECT_PUBLIC_HTTPS && config.publicBaseUrl() == null;
    boolean ready = verified && !needsPublicUrl;
    String detail =
        needsPublicUrl
            ? "Set a public HTTPS base URL for direct public delivery."
            : verified
                ? "Media delivery reachability was verified."
                : "Reachability not verified yet; the first publish probes the delivery URL.";
    return new DeliveryView(config, ready, verified, detail);
  }
}
