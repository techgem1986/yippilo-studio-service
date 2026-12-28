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
 * Facebook Page publishing adapter (FR-SOC-005/006, T052/T053): uploads the rendered MP4 to a Page
 * via the Graph API ({@code /{page-id}/videos}) with a description/title and Page visibility. The
 * Page access token is the authorized credential.
 */
public class FacebookPublishingAdapter implements SocialPublishingProvider {

  /** Graph API base URL and version. */
  public record Settings(String graphBaseUrl, String apiVersion) {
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
    }
  }

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Settings settings;
  private final SocialHttpTransport transport;

  public FacebookPublishingAdapter(Settings settings, SocialHttpTransport transport) {
    this.settings = settings;
    this.transport = transport;
  }

  @Override
  public SocialPlatform platform() {
    return SocialPlatform.FACEBOOK;
  }

  @Override
  public void validateMetadata(PublishingMetadata metadata) {
    if (metadata.caption() != null && metadata.caption().length() > 63206) {
      throw new PublishingProviderException(
          "FACEBOOK_CAPTION_TOO_LONG",
          false,
          false,
          "Facebook descriptions are limited to 63,206 characters.");
    }
  }

  @Override
  public UploadSession beginUpload(
      SocialAccountCredentials credentials, PublishingMetadata metadata) {
    return new UploadSession(
        "facebook-page-" + credentials.externalAccountId(),
        graph(credentials.externalAccountId() + "/videos"),
        0L,
        "Facebook Page video upload prepared");
  }

  @Override
  public PublishResult upload(
      SocialAccountCredentials credentials,
      UploadSession session,
      PublishingMetadata metadata,
      MediaUrl media) {
    requireUnexpired(media);
    Map<String, String> form = new java.util.LinkedHashMap<>();
    form.put("file_url", media.url());
    form.put("description", metadata.caption() == null ? "" : metadata.caption());
    if (metadata.title() != null && !metadata.title().isBlank()) {
      form.put("title", metadata.title());
    }
    SocialHttpTransport.Response response;
    try {
      response =
          transport.postForm(
              URI.create(session.uploadUrl()),
              Map.of(
                  "Authorization",
                  "Bearer " + credentials.accessToken(),
                  "Accept",
                  "application/json"),
              form(form),
              PublishingAdapterSupport.TIMEOUT);
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new PublishingProviderException(
          exception.code(), exception.retryable(), exception.authFailure(), exception.getMessage());
    }
    if (!response.success()) {
      throw classify("Facebook Page video upload", response.status());
    }
    String postId = null;
    try {
      JsonNode root = JSON.readTree(response.text());
      postId = text(root, "id");
    } catch (RuntimeException ignored) {
      // fall through to missing-id error
    }
    if (postId == null || postId.isBlank()) {
      throw new PublishingProviderException(
          "FACEBOOK_POST_ID_MISSING",
          true,
          false,
          "Facebook accepted the upload but did not return a post id.");
    }
    return new PublishResult(postId, "Published to Facebook Page as " + postId);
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
                          + "?fields=likes.summary(true),comments.summary(true),shares")),
              Map.of(
                  "Authorization",
                  "Bearer " + credentials.accessToken(),
                  "Accept",
                  "application/json"),
              PublishingAdapterSupport.TIMEOUT);
      if (!response.success()) {
        return Optional.empty();
      }
      JsonNode root = JSON.readTree(response.text());
      Long likes = summaryCount(root.get("likes"));
      Long comments = summaryCount(root.get("comments"));
      Long shares =
          root.has("shares") && root.get("shares").has("count")
              ? root.get("shares").get("count").asLong()
              : null;
      return Optional.of(
          new EngagementMetrics(
              null, null, likes, comments, shares, "Facebook post metrics snapshot"));
    } catch (RuntimeException exception) {
      return Optional.empty();
    }
  }

  private static Long summaryCount(JsonNode node) {
    if (node == null || !node.has("summary")) {
      return null;
    }
    JsonNode total = node.get("summary").get("total_count");
    return total == null || total.isNull() ? null : total.asLong();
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
