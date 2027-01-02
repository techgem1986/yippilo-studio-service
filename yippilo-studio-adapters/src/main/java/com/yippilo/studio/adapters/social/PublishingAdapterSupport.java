package com.yippilo.studio.adapters.social;

import com.yippilo.studio.application.social.port.SocialPublishingProvider.MediaUrl;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.PublishingProviderException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared helpers for publishing adapters: session encoding (JSON in the session id so resumable
 * upload state is persisted via the attempt history), error classification from HTTP status and
 * bounded detail messages that never echo tokens.
 */
final class PublishingAdapterSupport {

  static final Duration TIMEOUT = Duration.ofSeconds(60);
  private static final JsonMapper JSON = JsonMapper.builder().build();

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

  /** Same classification, plus the reason Meta's Graph API gave in its error body. */
  static PublishingProviderException classifyGraph(
      String operation, SocialHttpTransport.Response response) {
    PublishingProviderException base = classify(operation, response.status());
    String reason = graphError(response.text());
    return reason == null
        ? base
        : new PublishingProviderException(
            base.failureCode(),
            base.retryable(),
            base.authenticationFailure(),
            base.getMessage() + " " + reason);
  }

  private static String graphError(String body) {
    try {
      JsonNode error = JSON.readTree(body).get("error");
      JsonNode message = error.get("error_user_msg");
      if (message == null) {
        message = error.get("message");
      }
      String text = message.asString();
      if (text.length() > 300) {
        text = text.substring(0, 300);
      }
      JsonNode subcode = error.get("error_subcode");
      return "Meta says: "
          + text
          + " (code "
          + error.get("code").asInt()
          + (subcode == null ? "" : "/" + subcode.asInt())
          + ")";
    } catch (RuntimeException ignored) {
      return null;
    }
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
