package com.yippilo.studio.adapters.social;

import static com.yippilo.studio.adapters.social.PublishingAdapterSupport.bearer;
import static com.yippilo.studio.adapters.social.PublishingAdapterSupport.classify;
import static com.yippilo.studio.adapters.social.PublishingAdapterSupport.requireUnexpired;

import com.yippilo.studio.application.social.port.SocialPublishingProvider;
import com.yippilo.studio.domain.social.PublishingPayloadRules;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * YouTube Data API publishing adapter (FR-SOC-002/003, T052/T053): resumable upload session (init
 * with metadata, PUT the media bytes from the validated expiring URL, poll the session state for
 * reconciliation), privacy/title/description/tags validation and engagement metrics. Videos over
 * 60s use the standard upload endpoint; short portrait clips use the Shorts-compatible standard
 * upload too (YouTube Shorts are standard uploads with vertical aspect + <= 3 min).
 */
public class YouTubePublishingAdapter implements SocialPublishingProvider {

  /** API endpoints and upload page size for the YouTube adapter. */
  public record Settings(String apiBaseUrl, long uploadChunkBytes) {
    public Settings {
      apiBaseUrl = trim(apiBaseUrl, "https://www.googleapis.com");
      if (uploadChunkBytes <= 0) {
        uploadChunkBytes = 5L * 1024 * 1024;
      }
    }
  }

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Settings settings;
  private final SocialHttpTransport transport;

  public YouTubePublishingAdapter(Settings settings, SocialHttpTransport transport) {
    this.settings = settings;
    this.transport = transport;
  }

  @Override
  public SocialPlatform platform() {
    return SocialPlatform.YOUTUBE;
  }

  @Override
  public void validateMetadata(PublishingMetadata metadata) {
    if (metadata.title() == null || metadata.title().isBlank()) {
      throw new PublishingProviderException(
          "YOUTUBE_TITLE_REQUIRED", false, false, "YouTube requires a video title.");
    }
    if (metadata.title().length() > PublishingPayloadRules.MAX_YOUTUBE_TITLE_LENGTH) {
      throw new PublishingProviderException(
          "YOUTUBE_TITLE_TOO_LONG",
          false,
          false,
          "YouTube titles must be at most "
              + PublishingPayloadRules.MAX_YOUTUBE_TITLE_LENGTH
              + " characters.");
    }
    String privacy = metadata.privacy();
    if (privacy != null && !privacy.matches("PRIVATE|UNLISTED|PUBLIC")) {
      throw new PublishingProviderException(
          "INVALID_PRIVACY", false, false, "YouTube privacy must be PRIVATE, UNLISTED or PUBLIC.");
    }
  }

  @Override
  public UploadSession beginUpload(
      SocialAccountCredentials credentials, PublishingMetadata metadata) {
    Map<String, Object> snippet = new LinkedHashMap<>();
    snippet.put("title", metadata.title());
    snippet.put("description", metadata.caption() == null ? "" : metadata.caption());
    snippet.put("categoryId", "22");
    if (metadata.tags() != null && !metadata.tags().isEmpty()) {
      snippet.put("tags", metadata.tags());
    }
    Map<String, Object> status = new LinkedHashMap<>();
    status.put(
        "privacyStatus",
        metadata.privacy() == null
            ? "PRIVATE"
            : metadata.privacy().toLowerCase(java.util.Locale.ROOT));
    status.put("selfDeclaredMadeForKids", false);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("snippet", snippet);
    body.put("status", status);
    SocialHttpTransport.Response response;
    try {
      response =
          transport.postJson(
              URI.create(
                  settings.apiBaseUrl()
                      + "/upload/youtube/v3/videos?uploadType=resumable&part=snippet,status"),
              Map.of(
                  "Authorization", "Bearer " + credentials.accessToken(),
                  "Accept", "application/json",
                  "X-Upload-Content-Type", "video/mp4",
                  "X-Upload-Content-Length", "0"),
              JSON.writeValueAsString(body),
              PublishingAdapterSupport.TIMEOUT);
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new PublishingProviderException(
          exception.code(), exception.retryable(), exception.authFailure(), exception.getMessage());
    }
    if (!response.success()) {
      throw classify("YouTube upload initiation", response.status());
    }
    String uploadUrl = response.firstHeader("location");
    if (uploadUrl == null || uploadUrl.isBlank()) {
      throw new PublishingProviderException(
          "YOUTUBE_UPLOAD_SESSION_MISSING",
          true,
          false,
          "YouTube did not return a resumable upload location.");
    }
    return new UploadSession(uploadUrl, uploadUrl, 0L, "YouTube resumable upload session created");
  }

  @Override
  public PublishResult upload(
      SocialAccountCredentials credentials,
      UploadSession session,
      PublishingMetadata metadata,
      MediaUrl media) {
    requireUnexpired(media);
    String uploadUrl = session.uploadUrl();
    if (uploadUrl == null || uploadUrl.isBlank()) {
      throw new PublishingProviderException(
          "YOUTUBE_UPLOAD_SESSION_MISSING", true, false, "No YouTube resumable upload URL.");
    }
    SocialHttpTransport.Response stored = fetchMedia(media);
    SocialHttpTransport.Response response;
    try {
      response =
          transport.putBytes(
              URI.create(uploadUrl),
              Map.of(
                  "Authorization",
                  "Bearer " + credentials.accessToken(),
                  "Accept",
                  "application/json"),
              stored.body(),
              "video/mp4",
              PublishingAdapterSupport.TIMEOUT);
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new PublishingProviderException(
          exception.code(), exception.retryable(), exception.authFailure(), exception.getMessage());
    }
    if (!response.success()) {
      throw classify("YouTube video upload", response.status());
    }
    String videoId = null;
    try {
      JsonNode root = JSON.readTree(response.text());
      videoId = btnText(root, "id");
    } catch (RuntimeException ignored) {
      // The upload succeeded; the video id is resolved from the upload session.
    }
    if (videoId == null || videoId.isBlank()) {
      videoId = resolveUploadedVideoId(credentials, uploadUrl);
    }
    if (videoId == null || videoId.isBlank()) {
      throw new PublishingProviderException(
          "YOUTUBE_VIDEO_ID_MISSING",
          true,
          false,
          "YouTube accepted the upload but did not return a video id.");
    }
    return new PublishResult(videoId, "Uploaded to YouTube as " + videoId);
  }

  private SocialHttpTransport.Response fetchMedia(MediaUrl media) {
    SocialHttpTransport.Response stored;
    try {
      stored =
          transport.get(
              URI.create(media.url()),
              Map.of("Accept", "video/*"),
              PublishingAdapterSupport.TIMEOUT);
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new PublishingProviderException(
          exception.code(), exception.retryable(), false, exception.getMessage());
    }
    if (!stored.success() || stored.body() == null || stored.body().length == 0) {
      throw new PublishingProviderException(
          "MEDIA_DELIVERY_UNREACHABLE",
          true,
          false,
          "The delivered media URL could not be read (HTTP " + stored.status() + ").");
    }
    return stored;
  }

  private String resolveUploadedVideoId(SocialAccountCredentials credentials, String uploadUrl) {
    try {
      SocialHttpTransport.Response status =
          transport.putBytes(
              URI.create(uploadUrl),
              Map.of(
                  "Authorization", "Bearer " + credentials.accessToken(),
                  "Accept", "application/json",
                  "Content-Range", "bytes */0"),
              new byte[0],
              "application/octet-stream",
              PublishingAdapterSupport.TIMEOUT);
      if (status.success() || status.status() == 308) {
        JsonNode root = JSON.readTree(status.text());
        return btnText(root, "id");
      }
    } catch (RuntimeException ignored) {
      // Fall through to null; the caller records an explicit missing-id failure.
    }
    return null;
  }

  @Override
  public Optional<RemoteUploadStatus> checkUpload(
      SocialAccountCredentials credentials, UploadSession session) {
    if (session == null || session.uploadUrl() == null) {
      return Optional.empty();
    }
    try {
      SocialHttpTransport.Response response =
          transport.putBytes(
              URI.create(session.uploadUrl()),
              Map.of(
                  "Authorization", "Bearer " + credentials.accessToken(),
                  "Accept", "application/json",
                  "Content-Range", "bytes */0"),
              new byte[0],
              "application/octet-stream",
              PublishingAdapterSupport.TIMEOUT);
      if (response.success()) {
        JsonNode root = JSON.readTree(response.text());
        String videoId = btnText(root, "id");
        return Optional.of(
            new RemoteUploadStatus(
                videoId == null ? "UNKNOWN" : "COMPLETED",
                videoId,
                "YouTube upload session completed"));
      }
      if (response.status() == 308) {
        return Optional.of(new RemoteUploadStatus("IN_PROGRESS", null, "Upload incomplete"));
      }
      return Optional.of(
          new RemoteUploadStatus(
              "FAILED", null, "Upload session returned HTTP " + response.status()));
    } catch (RuntimeException exception) {
      return Optional.empty();
    }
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
                  settings.apiBaseUrl()
                      + "/youtube/v3/videos?part=statistics&id="
                      + URLEncoder.encode(externalPostId, StandardCharsets.UTF_8)),
              bearer(credentials.accessToken()),
              PublishingAdapterSupport.TIMEOUT);
      if (!response.success()) {
        return Optional.empty();
      }
      JsonNode items = JSON.readTree(response.text()).get("items");
      if (items == null || !items.isArray() || items.isEmpty()) {
        return Optional.empty();
      }
      JsonNode stats = items.get(0).get("statistics");
      return Optional.of(
          new EngagementMetrics(
              statLong(stats, "viewCount"),
              null,
              statLong(stats, "likeCount"),
              statLong(stats, "commentCount"),
              null,
              "YouTube statistics snapshot"));
    } catch (RuntimeException exception) {
      return Optional.empty();
    }
  }

  private static Long statLong(JsonNode node, String field) {
    if (node == null || node.get(field) == null || node.get(field).isNull()) {
      return null;
    }
    try {
      return Long.parseLong(node.get(field).asText());
    } catch (NumberFormatException exception) {
      return null;
    }
  }

  private static String btnText(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asText();
  }

  private static String trim(String value, String fallback) {
    String resolved = value == null || value.isBlank() ? fallback : value.trim();
    while (resolved.endsWith("/")) {
      resolved = resolved.substring(0, resolved.length() - 1);
    }
    return resolved;
  }
}
