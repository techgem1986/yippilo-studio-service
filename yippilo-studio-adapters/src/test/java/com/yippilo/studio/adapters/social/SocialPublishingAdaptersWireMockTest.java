package com.yippilo.studio.adapters.social;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.yippilo.studio.application.social.port.SocialPublishingProvider;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.MediaUrl;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.PublishingMetadata;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.PublishingProviderException;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.SocialAccountCredentials;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.UploadSession;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** WireMock contract tests for YouTube, Facebook Page and Instagram publishing adapters. */
class SocialPublishingAdaptersWireMockTest {

  private static WireMockServer server;
  private static final SocialHttpTransport TRANSPORT = new SocialHttpTransport();
  private static final Instant EXPIRES = Instant.now().plusSeconds(900);

  @BeforeAll
  static void start() {
    server = new WireMockServer(options().dynamicPort());
    server.start();
  }

  @AfterAll
  static void stop() {
    server.stop();
  }

  @BeforeEach
  void reset() {
    server.resetAll();
    server.stubFor(
        get(urlPathEqualTo("/graph/v23.0/page-1"))
            .willReturn(aResponse().withStatus(200).withBody("{\"access_token\":\"page-token\"}")));
  }

  private static String base() {
    return "http://localhost:" + server.port();
  }

  private static PublishingMetadata metadata(String title, String caption, String privacy) {
    return new PublishingMetadata(title, caption, privacy, List.of("demo"), true);
  }

  private static MediaUrl mediaUrl() {
    return new MediaUrl(base() + "/media/out.mp4", "video/mp4", 4, EXPIRES);
  }

  private static SocialAccountCredentials credentials(String id) {
    return new SocialAccountCredentials("token-1", "refresh-1", id);
  }

  @Test
  void youtubeResumableUploadReadsMediaUrlThenUploadsAndExposesEngagement() {
    server.stubFor(
        post(urlPathMatching("/api/upload/youtube/v3/videos.*"))
            .willReturn(
                aResponse().withStatus(200).withHeader("Location", base() + "/upload-session/1")));
    server.stubFor(
        get(urlPathEqualTo("/media/out.mp4"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "video/mp4")
                    .withBody("mp4bytes")));
    server.stubFor(
        com.github.tomakehurst.wiremock.client.WireMock.put(urlPathEqualTo("/upload-session/1"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"id\":\"yt-video-1\"}")));
    server.stubFor(
        get(urlPathEqualTo("/api/youtube/v3/videos"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"items\":[{\"id\":\"yt-video-1\",\"statistics\":{\"viewCount\":\"120\","
                            + "\"likeCount\":\"7\",\"commentCount\":\"2\"}}]}")));

    YouTubePublishingAdapter adapter =
        new YouTubePublishingAdapter(
            new YouTubePublishingAdapter.Settings(base() + "/api", 0), TRANSPORT);
    adapter.validateMetadata(metadata("Title", "Caption", "UNLISTED"));
    UploadSession session =
        adapter.beginUpload(credentials("UC1"), metadata("Title", "Caption", "UNLISTED"));
    assertThat(session.uploadUrl()).isEqualTo(base() + "/upload-session/1");

    SocialPublishingProvider.PublishResult result =
        adapter.upload(
            credentials("UC1"), session, metadata("Title", "Caption", "UNLISTED"), mediaUrl());
    assertThat(result.externalPostId()).isEqualTo("yt-video-1");

    SocialPublishingProvider.EngagementMetrics metrics =
        adapter.fetchEngagement(credentials("UC1"), "yt-video-1").orElseThrow();
    assertThat(metrics.views()).isEqualTo(120L);
    assertThat(metrics.likes()).isEqualTo(7L);
    assertThat(metrics.comments()).isEqualTo(2L);
  }

  @Test
  void adaptersClassifyProviderFailuresAndValidateMetadata() {
    server.stubFor(
        post(urlPathEqualTo("/graph/v23.0/page-1/videos"))
            .willReturn(
                aResponse().withStatus(401).withHeader("Content-Type", "application/json")));
    server.stubFor(
        post(urlPathEqualTo("/graph/v23.0/ig-1/media"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"id\":\"container-1\"}")));
    server.stubFor(
        get(urlPathEqualTo("/graph/v23.0/container-1"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"status_code\":\"FINISHED\"}")));
    server.stubFor(
        post(urlPathEqualTo("/graph/v23.0/ig-1/media_publish"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"id\":\"ig-media-1\"}")));

    FacebookPublishingAdapter facebook =
        new FacebookPublishingAdapter(
            new FacebookPublishingAdapter.Settings(base() + "/graph", "v23.0", 1, 0), TRANSPORT);
    UploadSession fbSession =
        facebook.beginUpload(credentials("page-1"), metadata("T", "c", "PRIVATE"));
    assertThatThrownBy(() ->
            facebook.upload(
                credentials("page-1"), fbSession, metadata("T", "c", "PRIVATE"), mediaUrl()))
        .isInstanceOf(PublishingProviderException.class)
        .satisfies(error -> {
          PublishingProviderException e = (PublishingProviderException) error;
          assertThat(e.failureCode()).isEqualTo("PUBLISHER_AUTH_FAILED");
          assertThat(e.authenticationFailure()).isTrue();
        });

    InstagramPublishingAdapter instagram =
        new InstagramPublishingAdapter(
            new InstagramPublishingAdapter.Settings(base() + "/graph", "v23.0", 3, 0), TRANSPORT);
    assertThatThrownBy(() -> instagram.validateMetadata(metadata(null, "x".repeat(2201), "PUBLIC")))
        .isInstanceOf(PublishingProviderException.class)
        .satisfies(error ->
            assertThat(((PublishingProviderException) error).failureCode())
                .isEqualTo("INSTAGRAM_CAPTION_TOO_LONG"));
    UploadSession igSession =
        instagram.beginUpload(credentials("ig-1"), metadata(null, "Caption #tag", "PUBLIC"));
    SocialPublishingProvider.PublishResult igResult =
        instagram.upload(
            credentials("ig-1"), igSession, metadata(null, "Caption #tag", "PUBLIC"), mediaUrl());
    assertThat(igResult.externalPostId()).isEqualTo("ig-media-1");
  }

  @Test
  void facebookKeepsTheStagedVideoUntilFacebookHasDownloadedIt() {
    server.stubFor(
        post(urlPathEqualTo("/graph/v23.0/page-1/videos"))
            .willReturn(aResponse().withStatus(200).withBody("{\"id\":\"fb-1\"}")));
    FacebookPublishingAdapter facebook =
        new FacebookPublishingAdapter(
            new FacebookPublishingAdapter.Settings(base() + "/graph", "v23.0", 2, 0), TRANSPORT);
    PublishingMetadata metadata = metadata("T", "c", "PUBLIC");
    UploadSession session = facebook.beginUpload(credentials("page-1"), metadata);

    stubFacebookStatus("{\"status\":{\"uploading_phase\":{\"status\":\"in_progress\"}}}");
    assertThat(
            facebook
                .upload(credentials("page-1"), session, metadata, mediaUrl())
                .mediaStillNeeded())
        .isTrue();

    stubFacebookStatus("{\"status\":{\"uploading_phase\":{\"status\":\"complete\"}}}");
    assertThat(
            facebook
                .upload(credentials("page-1"), session, metadata, mediaUrl())
                .mediaStillNeeded())
        .isFalse();
    server.verify(
        com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(
                urlPathEqualTo("/graph/v23.0/page-1/videos"))
            .withHeader(
                "Authorization",
                com.github.tomakehurst.wiremock.client.WireMock.equalTo("Bearer page-token")));

    stubFacebookStatus("{\"status\":{\"video_status\":\"error\"}}");
    assertThatThrownBy(
            () -> facebook.upload(credentials("page-1"), session, metadata, mediaUrl()))
        .isInstanceOf(PublishingProviderException.class)
        .hasMessageContaining("could not process");
  }

  @Test
  void facebookRejectionsCarryMetasReason() {
    server.stubFor(
        post(urlPathEqualTo("/graph/v23.0/page-1/videos"))
            .willReturn(
                aResponse()
                    .withStatus(400)
                    .withBody("{\"error\":{\"message\":\"Bad video\",\"code\":100}}")));
    FacebookPublishingAdapter facebook =
        new FacebookPublishingAdapter(
            new FacebookPublishingAdapter.Settings(base() + "/graph", "v23.0", 1, 0), TRANSPORT);
    PublishingMetadata metadata = metadata("T", "c", "PUBLIC");
    UploadSession session = facebook.beginUpload(credentials("page-1"), metadata);

    assertThatThrownBy(
            () -> facebook.upload(credentials("page-1"), session, metadata, mediaUrl()))
        .hasMessageContaining("HTTP 400")
        .hasMessageContaining("Meta says: Bad video (code 100)");
  }

  @Test
  void metaPublishingExplainsThatFirebaseStorageMustBeSetUp() {
    HttpMediaDeliveryAdapter delivery =
        new HttpMediaDeliveryAdapter(null, TRANSPORT, null, java.util.Optional::empty);
    assertThatThrownBy(
            () -> delivery.stage("out.mp4", "video/mp4", java.time.Duration.ofHours(1)))
        .hasMessageContaining("Set up Firebase Storage under Admin Settings");
  }

  private static void stubFacebookStatus(String body) {
    server.stubFor(
        get(urlPathEqualTo("/graph/v23.0/fb-1"))
            .willReturn(aResponse().withStatus(200).withBody(body)));
  }
}
