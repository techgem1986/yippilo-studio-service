package com.yippilo.studio.adapters.social;

import static com.yippilo.studio.adapters.social.PublishingAdapterSupport.classify;
import static com.yippilo.studio.adapters.social.PublishingAdapterSupport.requireUnexpired;

import com.yippilo.studio.application.social.port.SocialPublishingProvider;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Instagram professional-account publishing adapter (FR-SOC-008/009, T052/T053): creates a Reels
 * media container from the validated expiring media URL, polls the container status, then publishes
 * it. Capture and hashtag limits follow {@code PublishingPayloadRules}. The account must be a
 * professional account; the container id is kept as the upload session.
 */
public class InstagramPublishingAdapter implements SocialPublishingProvider {

  /** Graph API base URL and version plus the container poll settings. */
  public record Settings(
      String graphBaseUrl, String apiVersion, int statusPolls, long pollDelayMs) {
    public Settings {
      String base =
          graphBaseUrl == null || graphBaseUrl.isBlank()
              ? "https://graph.facebook.com"
              : graphBaseUrl.trim();
      while (base.endsWith("/")) {
        base = base.substring(0, base.length() - 1);
      }
      graphBaseUrl = base;
      apiVersion = apiVersion == null || apiVersion.isBlank() ? "v23.0" : apiVersion.trim();
      if (statusPolls <= 0) {
        statusPolls = 10;
      }
      if (pollDelayMs < 0) {
        pollDelayMs = 0;
      }
    }
  }

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Settings settings;
  private final SocialHttpTransport transport;

  public InstagramPublishingAdapter(Settings settings, SocialHttpTransport transport) {
    this.settings = settings;
    this.transport = transport;
  }

  @Override
  public SocialPlatform platform() {
    return SocialPlatform.INSTAGRAM;
  }

  @Override
  public void validateMetadata(PublishingMetadata metadata) {
    String caption = metadata.caption() == null ? "" : metadata.caption();
    if (caption.length() > 2200) {
      throw new PublishingProviderException(
          "INSTAGRAM_CAPTION_TOO_LONG",
          false,
          false,
          "Instagram captions are limited to 2,200 characters.");
    }
    if (com.yippilo.studio.domain.social.PublishingPayloadRules.hashtagCount(caption) > 30) {
      throw new PublishingProviderException(
          "INSTAGRAM_TOO_MANY_HASHTAGS",
          false,
          false,
          "Instagram captions may contain at most 30 hashtags.");
    }
  }

  @Override
  public UploadSession beginUpload(
      SocialAccountCredentials credentials, PublishingMetadata metadata) {
    return new UploadSession(
        "instagram-container-pending",
        null,
        0L,
        "Instagram container will be created from the media URL");
  }

  @Override
  public PublishResult upload(
      SocialAccountCredentials credentials,
      UploadSession session,
      PublishingMetadata metadata,
      MediaUrl media) {
    requireUnexpired(media);
    Map<String, String> createForm = new java.util.LinkedHashMap<>();
    createForm.put("media_type", "REELS");
    createForm.put("video_url", media.url());
    createForm.put("caption", metadata.caption() == null ? "" : metadata.caption());
    createForm.put("share_to_feed", "true");
    String containerId = null;
    try {
      SocialHttpTransport.Response created =
          transport.postForm(
              URI.create(graph(credentials.externalAccountId() + "/media")),
              Map.of(
                  "Authorization",
                  "Bearer " + credentials.accessToken(),
                  "Accept",
                  "application/json"),
              form(createForm),
              PublishingAdapterSupport.TIMEOUT);
      if (!created.success()) {
        throw classify("Instagram container creation", created.status());
      }
      containerId = text(JSON.readTree(created.text()), "id");
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new PublishingProviderException(
          exception.code(), exception.retryable(), exception.authFailure(), exception.getMessage());
    }
    if (containerId == null || containerId.isBlank()) {
      throw new PublishingProviderException(
          "INSTAGRAM_CONTAINER_MISSING",
          true,
          false,
          "Instagram did not return a media container id.");
    }
    awaitContainerReady(credentials, containerId);
    String mediaId = null;
    try {
      SocialHttpTransport.Response published =
          transport.postForm(
              URI.create(graph(credentials.externalAccountId() + "/media_publish")),
              Map.of(
                  "Authorization",
                  "Bearer " + credentials.accessToken(),
                  "Accept",
                  "application/json"),
              form(Map.of("creation_id", containerId)),
              PublishingAdapterSupport.TIMEOUT);
      if (!published.success()) {
        throw classify("Instagram container publish", published.status());
      }
      mediaId = text(JSON.readTree(published.text()), "id");
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new PublishingProviderException(
          exception.code(), exception.retryable(), exception.authFailure(), exception.getMessage());
    }
    if (mediaId == null || mediaId.isBlank()) {
      throw new PublishingProviderException(
          "INSTAGRAM_MEDIA_ID_MISSING",
          true,
          false,
          "Instagram published the container but did not return a media id.");
    }
    return new PublishResult(mediaId, "Published Instagram Reel as " + mediaId);
  }

  private void awaitContainerReady(SocialAccountCredentials credentials, String containerId) {
    for (int attempt = 0; attempt < settings.statusPolls(); attempt++) {
      try {
        SocialHttpTransport.Response status =
            transport.get(
                URI.create(
                    graph(
                        URLEncoder.encode(containerId, StandardCharsets.UTF_8)
                            + "?fields=status_code,status")),
                Map.of(
                    "Authorization",
                    "Bearer " + credentials.accessToken(),
                    "Accept",
                    "application/json"),
                PublishingAdapterSupport.TIMEOUT);
        if (status.success()) {
          String code = text(JSON.readTree(status.text()), "status_code");
          if ("FINISHED".equalsIgnoreCase(code)
              || "PUBLISHED".equalsIgnoreCase(code)
              || "READY".equalsIgnoreCase(code)) {
            return;
          }
          if ("ERROR".equalsIgnoreCase(code) || "EXPIRED".equalsIgnoreCase(code)) {
            throw new PublishingProviderException(
                "INSTAGRAM_CONTAINER_FAILED",
                false,
                false,
                "Instagram media container failed processing (" + code + ").");
          }
        }
      } catch (PublishingProviderException exception) {
        throw exception;
      } catch (RuntimeException ignored) {
        // transient status poll failure: retry until the poll budget is exhausted
      }
      if (settings.pollDelayMs() > 0) {
        try {
          Thread.sleep(settings.pollDelayMs());
        } catch (InterruptedException exception) {
          Thread.currentThread().interrupt();
          throw new PublishingProviderException(
              "INSTAGRAM_CONTAINER_POLL_INTERRUPTED",
              true,
              false,
              "Interrupted while waiting for the Instagram container.");
        }
      }
    }
    throw new PublishingProviderException(
        "INSTAGRAM_CONTAINER_TIMEOUT",
        true,
        false,
        "Instagram did not finish processing the media container in time.");
  }

  @Override
  public Optional<RemoteUploadStatus> checkUpload(
      SocialAccountCredentials credentials, UploadSession session) {
    return Optional.empty();
  }

  @Override
  public Optional<EngagementMetrics> fetchEngagement(
      SocialAccountCredentials credentials, String externalPostId) {
    if (externalPostId == null || externalPostId.isBlank()) {
      return Optional.empty();
    }
    try {
      SocialHttpTransport.Response response =
          transport.get(
              URI.create(
                  graph(
                      URLEncoder.encode(externalPostId, StandardCharsets.UTF_8)
                          + "/insights?metric=plays,likes,comments,shares")),
              Map.of(
                  "Authorization",
                  "Bearer " + credentials.accessToken(),
                  "Accept",
                  "application/json"),
              PublishingAdapterSupport.TIMEOUT);
      if (!response.success()) {
        return Optional.empty();
      }
      JsonNode data = JSON.readTree(response.text()).get("data");
      Long plays = null;
      Long likes = null;
      Long comments = null;
      Long shares = null;
      if (data != null && data.isArray()) {
        for (int i = 0; i < data.size(); i++) {
          JsonNode item = data.get(i);
          String name = text(item, "name");
          JsonNode values = item.get("values");
          Long value =
              values != null && values.isArray() && !values.isEmpty()
                  ? values.get(0).has("value") && !values.get(0).get("value").isNull()
                      ? values.get(0).get("value").asLong()
                      : null
                  : null;
          if ("plays".equals(name)) {
            plays = value;
          } else if ("likes".equals(name)) {
            likes = value;
          } else if ("comments".equals(name)) {
            comments = value;
          } else if ("shares".equals(name)) {
            shares = value;
          }
        }
      }
      return Optional.of(
          new EngagementMetrics(
              plays, null, likes, comments, shares, "Instagram insights snapshot"));
    } catch (RuntimeException exception) {
      return Optional.empty();
    }
  }

  private String graph(String path) {
    return settings.graphBaseUrl() + "/" + settings.apiVersion() + "/" + path;
  }

  private static String form(Map<String, String> params) {
    StringBuilder out = new StringBuilder();
    for (Map.Entry<String, String> entry : params.entrySet()) {
      if (out.length() > 0) {
        out.append('&');
      }
      out.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
          .append('=')
          .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
    }
    return out.toString();
  }

  private static String text(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asText();
  }
}
