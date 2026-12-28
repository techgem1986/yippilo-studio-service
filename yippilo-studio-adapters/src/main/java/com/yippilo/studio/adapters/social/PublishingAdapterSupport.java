package com.yippilo.studio.adapters.social;

import com.yippilo.studio.application.social.port.SocialPublishingProvider.MediaUrl;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.PublishingProviderException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Shared helpers for publishing adapters: session encoding (JSON in the session id so resumable
 * upload state is persisted via the attempt history), error classification from HTTP status and
 * bounded detail messages that never echo tokens.
 */
final class PublishingAdapterSupport {

  static final Duration TIMEOUT = Duration.ofSeconds(60);

  private PublishingAdapterSupport() {}

  /** Maps an HTTP status to a classified publishing failure. */
  static PublishingProviderException classify(String operation, int status) {
    if (status == 401 || status == 403) {
      return new PublishingProviderException(
          "PUBLISHER_AUTH_FAILED",
          false,
          true,
          "The provider rejected the authorization during "
              + operation
              + " (HTTP "
              + status
              + ").");
    }
    if (status == 429) {
      return new PublishingProviderException(
          "PUBLISHER_RATE_LIMITED",
          true,
          false,
          "The provider rate-limited " + operation + " (HTTP 429).");
    }
    if (status == 400 || status == 422) {
      return new PublishingProviderException(
          "PUBLISHER_INVALID_REQUEST",
          false,
          false,
          "The provider rejected the upload during " + operation + " (HTTP " + status + ").");
    }
    if (status >= 500) {
      return new PublishingProviderException(
          "PUBLISHER_UNAVAILABLE",
          true,
          false,
          "The provider is unavailable during " + operation + " (HTTP " + status + ").");
    }
    return new PublishingProviderException(
        "PUBLISHER_ERROR",
        false,
        false,
        "The provider returned HTTP " + status + " during " + operation + ".");
  }

  static String detailFor(SocialHttpTransport.Response response) {
    String text = response.text();
    if (text == null) {
      return "";
    }
    String flattened = text.replaceAll("\\s+", " ").trim();
    return flattened.length() > 240 ? flattened.substring(0, 240) : flattened;
  }

  static Map<String, String> bearer(String token) {
    return Map.of("Authorization", "Bearer " + token, "Accept", "application/json");
  }

  /** Validates that the media URL expires in the future before a provider upload starts. */
  static void requireUnexpired(MediaUrl media) {
    if (media == null || media.url() == null || media.url().isBlank()) {
      throw new PublishingProviderException(
          "MEDIA_DELIVERY_MISSING", false, false, "No media URL was delivered for publishing.");
    }
    if (media.expiresAt() != null && media.expiresAt().isBefore(Instant.now())) {
      throw new PublishingProviderException(
          "MEDIA_URL_EXPIRED",
          true,
          false,
          "The media delivery URL expired before the upload started.");
    }
  }
}
