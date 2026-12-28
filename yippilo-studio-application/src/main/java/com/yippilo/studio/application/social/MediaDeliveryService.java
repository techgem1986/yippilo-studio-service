package com.yippilo.studio.application.social;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.MediaDeliveryConfigRepository;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import com.yippilo.studio.domain.social.MediaDeliveryMode;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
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
  private final WorkspaceService workspaceService;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final Clock clock;

  public MediaDeliveryService(
      MediaDeliveryConfigRepository configRepository,
      MediaDeliveryPort deliveryPort,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock) {
    this.configRepository = configRepository;
    this.deliveryPort = deliveryPort;
    this.workspaceService = workspaceService;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.clock = clock;
  }

  public DeliveryView get(UUID actorUserId, UUID workspaceId) {
    SocialAccess.requireMember(workspaceService, workspaceId, actorUserId);
    return view(configRepository.getOrDefault(workspaceId));
  }

  /** Revokes a temporary media URL (best effort); permanent modes are no-ops. */
  public void revoke(MediaDeliveryPort.DeliveredMedia media) {
    if (media == null) {
      return;
    }
    deliveryPort.revoke(media);
  }

  /** Updates the media-delivery configuration (workspace ADMIN, FR-SOC-002 readiness). */
  public DeliveryView update(
      UUID actorUserId,
      UUID workspaceId,
      String mode,
      String publicBaseUrl,
      Integer signedUrlTtlSeconds) {
    SocialAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    MediaDeliveryMode parsedMode =
        MediaDeliveryMode.parse(mode)
            .orElseThrow(() ->
                ApplicationException.validation(
                    "INVALID_MEDIA_DELIVERY_MODE",
                    "mode must be DIRECT_PUBLIC_HTTPS, TEMPORARY_SIGNED_HOSTING or"
                        + " HOSTED_RELAY."));
    MediaDeliveryConfig current = configRepository.getOrDefault(workspaceId);
    MediaDeliveryConfig next;
    try {
      next =
          new MediaDeliveryConfig(
              workspaceId,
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
              workspaceId,
              actorUserId,
              "MEDIA_DELIVERY_UPDATED",
              "media_delivery_config",
              workspaceId.toString(),
              Map.of(
                  "mode", stored.mode().name(),
                  "publicBaseUrl", stored.publicBaseUrl() == null ? "" : stored.publicBaseUrl(),
                  "signedUrlTtlSeconds", stored.signedUrlTtlSeconds())));
      return view(stored);
    });
  }

  /**
   * Delivers an expiring media URL for a rendered object and validates reachability; persists the
   * reachability verification timestamp on success. Throws explicit coded errors otherwise.
   */
  public MediaDeliveryPort.DeliveredMedia deliverReachable(
      UUID workspaceId, String objectKey, String contentType) {
    MediaDeliveryConfig config = configRepository.getOrDefault(workspaceId);
    MediaDeliveryPort.DeliveredMedia media;
    try {
      media = deliveryPort.deliver(config, objectKey, contentType);
    } catch (MediaDeliveryPort.MediaDeliveryException exception) {
      throw ApplicationException.serviceUnavailable(
          exception.failureCode(), exception.getMessage());
    }
    MediaDeliveryPort.Reachability reachability = deliveryPort.checkReachable(media.url());
    if (!reachability.reachable()) {
      deliveryPort.revoke(media);
      throw ApplicationException.serviceUnavailable(
          "MEDIA_NOT_PUBLICLY_REACHABLE",
          "The media delivery URL is not publicly reachable ("
              + reachability.detail()
              + "). Configure the media-delivery mode before publishing."
              + (reachability.httpStatus() > 0 ? " HTTP " + reachability.httpStatus() : ""));
    }
    Instant now = clock.instant();
    configRepository.upsert(
        new MediaDeliveryConfig(
            config.workspaceId(),
            config.mode(),
            config.publicBaseUrl(),
            config.signedUrlTtlSeconds(),
            now,
            now));
    return media;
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
