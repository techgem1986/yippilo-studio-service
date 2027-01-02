package com.yippilo.studio.adapters.social;

import static com.yippilo.studio.adapters.social.PublishingAdapterSupport.classifyGraph;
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

  /**
   * Graph API base URL and version, plus how long to wait for Facebook to download the video.
   */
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
    SocialAccountCredentials page = asPage(credentials);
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
                  "Bearer " + page.accessToken(),
                  "Accept",
                  "application/json"),
              form(form),
              PublishingAdapterSupport.TIMEOUT);
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new PublishingProviderException(
          exception.code(), exception.retryable(), exception.authFailure(), exception.getMessage());
    }
    if (!response.success()) {
      throw classifyGraph("Facebook Page video upload", response);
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
    boolean fetched = awaitVideoFetched(page, postId);
    return new PublishResult(postId, "Published to Facebook Page as " + postId, !fetched);
  }

  /**
   * The connected account holds the person's token, but Facebook only lets the Page's own token
   * post to it, so that is looked up before each call.
   */
  private SocialAccountCredentials asPage(SocialAccountCredentials credentials) {
    String token = null;
    try {
      SocialHttpTransport.Response response =
          transport.get(
              URI.create(
                  graph(
                      URLEncoder.encode(credentials.externalAccountId(), StandardCharsets.UTF_8)
                          + "?fields=access_token")),
              PublishingAdapterSupport.bearer(credentials.accessToken()),
              PublishingAdapterSupport.TIMEOUT);
      if (response.success()) {
        token = text(JSON.readTree(response.text()), "access_token");
      } else {
        PublishingProviderException failure = classifyGraph("Facebook Page access", response);
        if (failure.authenticationFailure()) {
          throw failure;
        }
      }
    } catch (PublishingProviderException exception) {
      throw exception;
    } catch (RuntimeException ignored) {
      // Reported below; nothing has been posted yet.
    }
    if (token == null || token.isBlank()) {
      throw new PublishingProviderException(
          "FACEBOOK_PAGE_TOKEN_UNAVAILABLE",
          true,
          false,
          "Facebook did not give access to the Page. Reconnect Facebook, then retry.");
    }
    return new SocialAccountCredentials(
        token, credentials.refreshToken(), credentials.externalAccountId());
  }

  /**
   * Facebook downloads {@code file_url} after accepting the post. Returns false when it could not
   * be confirmed in time, so the staged file is kept.
   */
  private boolean awaitVideoFetched(SocialAccountCredentials credentials, String videoId) {
    for (int attempt = 0; attempt < settings.statusPolls(); attempt++) {
      String videoStatus = null;
      String uploadStatus = null;
      try {
        SocialHttpTransport.Response response =
            transport.get(
                URI.create(
                    graph(URLEncoder.encode(videoId, StandardCharsets.UTF_8) + "?fields=status")),
                Map.of(
                    "Authorization",
                    "Bearer " + credentials.accessToken(),
                    "Accept",
                    "application/json"),
                PublishingAdapterSupport.TIMEOUT);
        if (response.success()) {
          JsonNode status = JSON.readTree(response.text()).get("status");
          videoStatus = text(status, "video_status");
          uploadStatus = text(status == null ? null : status.get("uploading_phase"), "status");
        }
      } catch (RuntimeException ignored) {
        // The post already exists, so a failed status check must not fail the publish.
      }
      if ("error".equalsIgnoreCase(videoStatus)) {
        throw new PublishingProviderException(
            "FACEBOOK_VIDEO_PROCESSING_FAILED",
            false,
            false,
            "Facebook could not process the video (post " + videoId + ").");
      }
      if ("ready".equalsIgnoreCase(videoStatus) || "complete".equalsIgnoreCase(uploadStatus)) {
        return true;
      }
      try {
        Thread.sleep(Math.max(0, settings.pollDelayMs()));
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return false;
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
                  "Bearer " + asPage(credentials).accessToken(),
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
