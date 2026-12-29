package com.yippilo.studio.boot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.yippilo.studio.adapters.social.FacebookPublishingAdapter;
import com.yippilo.studio.adapters.social.GoogleOAuthProvider;
import com.yippilo.studio.adapters.social.HttpMediaDeliveryAdapter;
import com.yippilo.studio.adapters.social.InstagramPublishingAdapter;
import com.yippilo.studio.adapters.social.MetaOAuthProvider;
import com.yippilo.studio.adapters.social.SocialHttpTransport;
import com.yippilo.studio.adapters.social.YouTubePublishingAdapter;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.MediaDeliveryService;
import com.yippilo.studio.application.social.OAuthStateService;
import com.yippilo.studio.application.social.PublishingJobService;
import com.yippilo.studio.application.social.PublishingJobService.CreatePublishingJobCommand;
import com.yippilo.studio.application.social.SocialAccountService;
import com.yippilo.studio.application.social.SocialAnalyticsService;
import com.yippilo.studio.application.social.SocialTokenCipher;
import com.yippilo.studio.application.social.port.EngagementRepository;
import com.yippilo.studio.application.social.port.MediaDeliveryConfigRepository;
import com.yippilo.studio.application.social.port.OAuthAppCredentials;
import com.yippilo.studio.application.social.port.PublishingAttemptRepository;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.application.social.port.SocialPublishingProvider;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.social.ApprovalStatus;
import com.yippilo.studio.domain.social.AuthorizationStatus;
import com.yippilo.studio.domain.social.MediaDeliveryMode;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.PublishingStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 7 gate: social OAuth (state/PKCE, encrypted tokens), media delivery, publishing job
 * lifecycle, provider uploads through WireMock adapters, safe retry, expiry reconciliation and
 * engagement analytics against real PostgreSQL and WireMock. No real social provider is called.
 */
@Tag("integration")
@Tag("phase-7")
@AutoConfigureMockMvc
class SocialPublishingIT extends AbstractIntegrationTest {

  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";
  private static final String RAW_ACCESS = "ya29.live-access-token-123456";
  private static final String RAW_REFRESH = "1//live-refresh-token-999";

  private static WireMockServer wireMock;
  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private SocialAccountRepository accountRepository;
  @Autowired private MediaDeliveryConfigRepository deliveryConfigRepository;
  @Autowired private PublishingJobRepository jobRepository;
  @Autowired private PublishingAttemptRepository attemptRepository;
  @Autowired private EngagementRepository engagementRepository;
  @Autowired private VideoProjectRepository projectRepository;
  @Autowired private VideoRenderRepository renderRepository;
  @Autowired private SecretCipher secretCipher;
  @Autowired private IdGenerator idGenerator;
  @Autowired private TransactionRunner transactions;
  @Autowired private AuditPort auditPort;
  @Autowired private ObjectStoragePort objectStoragePort;
  @Autowired private Clock clock;

  private UUID adminUserId;
  private UUID workspaceId;
  private SocialAccountService accountService;
  private MediaDeliveryService mediaDeliveryService;
  private PublishingJobService jobService;
  private SocialAnalyticsService analyticsService;

  @BeforeAll
  static void startWireMock() {
    wireMock = new WireMockServer(options().dynamicPort());
    wireMock.start();
  }

  @AfterAll
  static void stopWireMock() {
    wireMock.stop();
  }

  private static String base() {
    return "http://localhost:" + wireMock.port();
  }

  @BeforeEach
  void setUp() {
    wireMock.resetAll();
    adminUserId =
        jdbc.sql("SELECT id FROM users WHERE email = 'admin@yippilo.local'")
            .query(UUID.class)
            .single();
    workspaceId =
        workspaceService
            .create(
                adminUserId,
                "Social Studio " + UUID.randomUUID(),
                WorkspaceType.LOCAL,
                "UTC",
                "USD")
            .id();
    SocialHttpTransport transport = new SocialHttpTransport();
    SocialTokenCipher tokenCipher = new SocialTokenCipher(secretCipher);
    OAuthStateService stateService = new OAuthStateService(accountRepository, idGenerator, clock);
    List<SocialOAuthProvider> oauthProviders =
        List.of(
            new GoogleOAuthProvider(
                new GoogleOAuthProvider.Settings(
                    base() + "/google-auth",
                    base() + "/google",
                    base() + "/google-api",
                    List.of(),
                    () -> Optional.of(new OAuthAppCredentials("google-client", "google-secret")),
                    () -> "ENVIRONMENT"),
                transport),
            new MetaOAuthProvider(
                new MetaOAuthProvider.Settings(
                    base() + "/meta-auth",
                    base() + "/meta",
                    "v23.0",
                    () -> Optional.of(new OAuthAppCredentials("meta-client", "meta-secret")),
                    () -> "ENVIRONMENT"),
                transport));
    accountService =
        new SocialAccountService(
            accountRepository,
            stateService,
            tokenCipher,
            oauthProviders,
            workspaceService,
            auditPort,
            transactions,
            idGenerator,
            clock,
            "http://localhost:8080");
    mediaDeliveryService =
        new MediaDeliveryService(
            deliveryConfigRepository,
            new HttpMediaDeliveryAdapter(
                objectStoragePort, transport, new HttpMediaDeliveryAdapter.Settings("")),
            workspaceService,
            auditPort,
            transactions,
            clock);
    List<SocialPublishingProvider> providers =
        List.of(
            new YouTubePublishingAdapter(
                new YouTubePublishingAdapter.Settings(base() + "/api", 0), transport),
            new FacebookPublishingAdapter(
                new FacebookPublishingAdapter.Settings(base() + "/graph", "v23.0"), transport),
            new InstagramPublishingAdapter(
                new InstagramPublishingAdapter.Settings(base() + "/graph", "v23.0", 3, 0),
                transport));
    jobService =
        new PublishingJobService(
            jobRepository,
            attemptRepository,
            accountRepository,
            projectRepository,
            renderRepository,
            engagementRepository,
            accountService,
            mediaDeliveryService,
            providers,
            workspaceService,
            auditPort,
            transactions,
            idGenerator,
            clock);
    analyticsService =
        new SocialAnalyticsService(
            engagementRepository,
            jobRepository,
            accountRepository,
            accountService,
            providers,
            workspaceService,
            transactions,
            idGenerator,
            clock);
  }

  /** Configures WireMock for Google OAuth + YouTube upload + media reachability. */
  private void stubGoogleAndYouTube() {
    wireMock.stubFor(
        WireMock.post(WireMock.urlPathEqualTo("/google/token"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"access_token\":\""
                            + RAW_ACCESS
                            + "\",\"refresh_token\":\""
                            + RAW_REFRESH
                            + "\",\"expires_in\":3600,\"scope\":\"https://www.googleapis.com/auth/youtube.upload\",\"token_type\":\"Bearer\"}")));
    wireMock.stubFor(
        WireMock.get(WireMock.urlPathEqualTo("/google-api/youtube/v3/channels"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"items\":[{\"id\":\"UC123\",\"snippet\":{\"title\":\"Creator Channel\"}}]}")));
    wireMock.stubFor(
        WireMock.post(WireMock.urlPathMatching("/api/upload/youtube/v3/videos.*"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Location", base() + "/yt-upload/session-1")));
    wireMock.stubFor(
        WireMock.put(WireMock.urlPathEqualTo("/yt-upload/session-1"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"id\":\"yt-video-1\"}")));
    wireMock.stubFor(
        WireMock.get(WireMock.urlPathEqualTo("/api/youtube/v3/videos"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"items\":[{\"id\":\"yt-video-1\",\"statistics\":{\"viewCount\":\"120\","
                            + "\"likeCount\":\"7\",\"commentCount\":\"2\"}}]}")));
  }

  private record Csrf(String cookie, String token) {}

  private record Auth(String sessionCookie, Csrf csrf) {}

  private Auth loginAdmin() throws Exception {
    MvcResult session =
        mockMvc.perform(get("/api/v1/auth/session")).andExpect(status().isOk()).andReturn();
    JsonNode sessionBody = json.readTree(session.getResponse().getContentAsString());
    Cookie xsrf = session.getResponse().getCookie("XSRF-TOKEN");
    Csrf csrf = new Csrf(xsrf.getValue(), sessionBody.get("csrfToken").asText());
    MvcResult result =
        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .cookie(new Cookie("XSRF-TOKEN", csrf.cookie()))
                    .header("X-XSRF-TOKEN", csrf.token())
                    .content(
                        "{\"email\":\""
                            + ADMIN_EMAIL
                            + "\",\"password\":\""
                            + ADMIN_PASSWORD
                            + "\"}"))
            .andReturn();
    Cookie sessionCookie = result.getResponse().getCookie("YIPPILO_SESSION");
    return new Auth(sessionCookie.getValue(), csrf);
  }

  private MockHttpServletRequestBuilder authed(
      MockHttpServletRequestBuilder builder, Auth auth, boolean unsafe) {
    return authed(builder, auth, unsafe, workspaceId.toString());
  }

  private MockHttpServletRequestBuilder authed(
      MockHttpServletRequestBuilder builder, Auth auth, boolean unsafe, String workspaceHeader) {
    builder
        .cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()))
        .header("X-Workspace-Id", workspaceHeader);
    if (unsafe) {
      builder
          .cookie(new Cookie("XSRF-TOKEN", auth.csrf().cookie()))
          .header("X-XSRF-TOKEN", auth.csrf().token());
    }
    return builder;
  }

  private JsonNode body(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString());
  }

  private String problemCode(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString()).get("code").asText();
  }

  /** Creates a project with a successful render row and a real stored output object. */
  private UUID seedPublishedProject(String title) {
    return seedPublishedProject(title, true);
  }

  /**
   * Creates a video project with a successful render row pointing at a render output key; the
   * object is stored in SeaweedFS when {@code storeObject} is true (needed for reachability
   * probes).
   */
  private UUID seedPublishedProject(String title, boolean storeObject) {
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    UUID projectId = UUID.randomUUID();
    UUID renderId = UUID.randomUUID();
    String outputKey =
        "workspaces/"
            + workspaceId
            + "/videos/"
            + projectId
            + "/renders/"
            + renderId
            + "/output.mp4";
    jdbc.sql(
            "INSERT INTO video_projects (id, workspace_id, title, production_status, aspect_ratio,"
                + " resolution, fps, manifest_revision, subtitle_style, brand_watermark, created_by,"
                + " created_at, updated_at) VALUES (?, ?, ?, 'READY', '9:16', '720p', 24, 2,"
                + " 'CAPTION_BLOCK', false, ?, ?, ?)")
        .params(projectId, workspaceId, title, adminUserId, now, now)
        .update();
    jdbc.sql(
            "INSERT INTO video_renders (id, project_id, workspace_id, version, status,"
                + " manifest_revision, quality, aspect_ratio, resolution, fps, renderer,"
                + " output_object_key, output_content_type, output_size_bytes, duration_seconds,"
                + " created_by, created_at) VALUES (?, ?, ?, 1, 'SUCCEEDED', 2, 'DRAFT', '9:16',"
                + " '720p', 24, 'FFMPEG', ?, 'video/mp4', 4096, 3.0, ?, ?)")
        .params(renderId, projectId, workspaceId, outputKey, adminUserId, now)
        .update();
    if (storeObject) {
      byte[] bytes = "fake-mp4-output-bytes".getBytes(StandardCharsets.UTF_8);
      objectStoragePort.put(outputKey, new ByteArrayInputStream(bytes), bytes.length, "video/mp4");
    }
    return projectId;
  }

  /** Connects a YouTube account through the real OAuth start -> callback flow. */
  private SocialAccount connectYouTubeAccount() {
    stubGoogleAndYouTube();
    var start = accountService.startConnect(adminUserId, workspaceId, SocialPlatform.YOUTUBE, null);
    return accountService.completeCallback(
        SocialPlatform.YOUTUBE, "code-1", stateOf(start.authorizationUrl()));
  }

  private static String stateOf(String authorizationUrl) {
    int index = authorizationUrl.indexOf("state=");
    String state = authorizationUrl.substring(index + "state=".length());
    int amp = state.indexOf('&');
    return amp >= 0 ? state.substring(0, amp) : state;
  }

  @Test
  void connectsAccountViaOAuthEncryptsTokensAndRejectsStateReuse() throws Exception {
    SocialAccount account = connectYouTubeAccount();
    assertThat(account.platform()).isEqualTo(SocialPlatform.YOUTUBE);
    assertThat(account.externalAccountId()).isEqualTo("UC123");
    assertThat(account.accountName()).isEqualTo("Creator Channel");
    assertThat(account.authorizationStatus()).isEqualTo(AuthorizationStatus.CONNECTED);
    assertThat(account.encryptedAccessToken()).isNotEmpty();
    assertThat(new String(account.encryptedAccessToken(), StandardCharsets.ISO_8859_1))
        .doesNotContain(RAW_ACCESS);
    assertThat(accountService.accessToken(account)).isEqualTo(RAW_ACCESS);
    assertThat(accountService.refreshTokenValue(account)).isEqualTo(RAW_REFRESH);

    assertThatThrownBy(
            () -> accountService.completeCallback(SocialPlatform.YOUTUBE, "code-1", "reused"))
        .isInstanceOf(ApplicationException.class)
        .extracting(e -> ((ApplicationException) e).code())
        .isEqualTo("OAUTH_STATE_INVALID");

    Auth auth = loginAdmin();
    MvcResult listed =
        mockMvc
            .perform(authed(get("/api/v1/social/accounts"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    String listedJson = listed.getResponse().getContentAsString();
    assertThat(listedJson)
        .contains("Creator Channel")
        .doesNotContain(RAW_ACCESS)
        .doesNotContain(RAW_REFRESH);
  }

  @Test
  void publishingLifecyclePublishesViaYouTubeAdapterRetriesSafelyAndReportsAnalytics()
      throws Exception {
    SocialAccount account = connectYouTubeAccount();
    UUID projectId = seedPublishedProject("Launch Trailer");
    Auth auth = loginAdmin();

    MvcResult config =
        mockMvc
            .perform(
                authed(put("/api/v1/social/media-delivery"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"mode\":\"TEMPORARY_SIGNED_HOSTING\",\"signedUrlTtlSeconds\":900}"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(config).get("mode").asText()).isEqualTo("TEMPORARY_SIGNED_HOSTING");

    Instant due = Instant.now().minusSeconds(60);
    Map<String, Object> createPayload = new LinkedHashMap<>();
    createPayload.put("videoProjectId", projectId.toString());
    createPayload.put("socialAccountId", account.id().toString());
    createPayload.put("scheduledAt", due.toString());
    createPayload.put("title", "Launch Trailer");
    createPayload.put("caption", "Watch the launch #demo");
    createPayload.put("privacy", "UNLISTED");
    createPayload.put("requireApproval", true);
    createPayload.put("idempotencyKey", "pub-1");
    MvcResult created =
        mockMvc
            .perform(
                authed(post("/api/v1/publishing/jobs"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(createPayload)))
            .andExpect(status().isCreated())
            .andReturn();
    JsonNode job = body(created);
    UUID jobId = UUID.fromString(job.get("id").asText());
    assertThat(job.get("status").asText()).isEqualTo("APPROVAL_REQUIRED");
    assertThat(job.get("approvalStatus").asText()).isEqualTo("PENDING");

    MvcResult replay =
        mockMvc
            .perform(
                authed(post("/api/v1/publishing/jobs"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(createPayload)))
            .andExpect(status().isCreated())
            .andReturn();
    assertThat(body(replay).get("id").asText()).isEqualTo(jobId.toString());

    Map<String, Object> duplicate = new LinkedHashMap<>(createPayload);
    duplicate.put("idempotencyKey", "pub-2");
    MvcResult dup =
        mockMvc
            .perform(
                authed(post("/api/v1/publishing/jobs"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(duplicate)))
            .andReturn();
    assertThat(dup.getResponse().getStatus()).isEqualTo(409);
    assertThat(problemCode(dup)).isEqualTo("DUPLICATE_PUBLISHING_JOB");

    assertThat(jobService.publishJob(jobId).job().status())
        .isEqualTo(PublishingStatus.APPROVAL_REQUIRED);

    mockMvc
        .perform(authed(post("/api/v1/publishing/jobs/" + jobId + "/approve"), auth, true))
        .andExpect(status().isOk());
    MvcResult approved =
        mockMvc
            .perform(authed(get("/api/v1/publishing/jobs/" + jobId), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(approved).get("job").get("status").asText()).isEqualTo("SCHEDULED");

    wireMock.stubFor(
        WireMock.get(WireMock.urlPathMatching("/yt-media/.*"))
            .willReturn(
                aResponse()
                    .withStatus(206)
                    .withHeader("Content-Type", "video/mp4")
                    .withBody("mp4bytes")));

    PublishingJobService.PublishOutcome outcome = jobService.publishJob(jobId);
    assertThat(outcome.published()).as("publish detail: %s", outcome.detail()).isTrue();
    assertThat(outcome.job().status()).isEqualTo(PublishingStatus.PUBLISHED);
    assertThat(outcome.job().externalPostId()).isEqualTo("yt-video-1");
    assertThat(
            wireMock.findAll(
                WireMock.postRequestedFor(
                    WireMock.urlPathMatching("/api/upload/youtube/v3/videos.*"))))
        .hasSize(1);
    assertThat(attemptRepository.listByJob(jobId))
        .anyMatch(attempt ->
            "SUCCEEDED".equals(attempt.status()) && "yt-video-1".equals(attempt.externalPostId()));

    assertThatThrownBy(() -> jobService.retry(adminUserId, workspaceId, jobId))
        .isInstanceOf(ApplicationException.class)
        .extracting(e -> ((ApplicationException) e).code())
        .isEqualTo("PUBLISHING_JOB_NOT_RETRYABLE");

    assertThat(analyticsService.captureSnapshots(workspaceId)).isEqualTo(1);
    MvcResult overview =
        mockMvc
            .perform(authed(get("/api/v1/analytics/overview"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode analytics = body(overview);
    assertThat(analytics.get("metricsAvailability").asText()).isEqualTo("AVAILABLE");
    assertThat(analytics.get("totalViews").asLong()).isEqualTo(120L);
    assertThat(analytics.get("publishedPosts").get(0).get("externalPostId").asText())
        .isEqualTo("yt-video-1");

    UUID otherWorkspace =
        workspaceService
            .create(
                adminUserId, "Other Social " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD")
            .id();
    mockMvc
        .perform(
            authed(get("/api/v1/publishing/jobs/" + jobId), auth, false, otherWorkspace.toString()))
        .andExpect(status().isNotFound());
  }

  @Test
  void expiredTokensPausePublishingAndFailedUploadRetriesAfterRefresh() throws Exception {
    SocialAccount account = connectYouTubeAccount();
    UUID projectId = seedPublishedProject("Retry Trailer");
    wireMock.stubFor(
        WireMock.get(WireMock.urlPathMatching("/yt-media/.*"))
            .willReturn(
                aResponse()
                    .withStatus(206)
                    .withHeader("Content-Type", "video/mp4")
                    .withBody("mp4bytes")));
    deliveryConfigRepository.upsert(
        new com.yippilo.studio.domain.social.MediaDeliveryConfig(
            workspaceId,
            MediaDeliveryMode.TEMPORARY_SIGNED_HOSTING,
            null,
            900,
            null,
            Instant.now()));

    Instant due = Instant.now().minusSeconds(30);
    PublishingJob job =
        jobService.create(
            adminUserId,
            workspaceId,
            new CreatePublishingJobCommand(
                projectId,
                account.id(),
                due,
                "Caption",
                "Retry Trailer",
                "PRIVATE",
                false,
                "retry-1"));
    assertThat(job.approvalStatus()).isEqualTo(ApprovalStatus.NOT_REQUIRED);
    assertThat(job.status()).isEqualTo(PublishingStatus.SCHEDULED);

    jdbc.sql(
            "UPDATE social_accounts SET token_expires_at = ?::timestamptz,"
                + " authorization_status = 'EXPIRED' WHERE id = ?")
        .params(OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(120), account.id())
        .update();
    wireMock.stubFor(
        WireMock.post(WireMock.urlPathEqualTo("/google/token"))
            .withRequestBody(containing("refresh_token="))
            .willReturn(aResponse().withStatus(400)));
    PublishingJobService.PublishOutcome paused = jobService.publishJob(job.id());
    assertThat(paused.published()).isFalse();
    assertThat(paused.job().status()).isEqualTo(PublishingStatus.FAILED);

    wireMock.stubFor(
        WireMock.post(WireMock.urlPathEqualTo("/google/token"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"access_token\":\"ya29.refreshed\",\"expires_in\":3600}")));
    PublishingJob rearmed = jobService.retry(adminUserId, workspaceId, job.id());
    assertThat(rearmed.status()).isEqualTo(PublishingStatus.SCHEDULED);
    assertThat(rearmed.retryCount()).isEqualTo(1);
    PublishingJobService.PublishOutcome retried = jobService.publishJob(job.id());
    assertThat(retried.published()).as("retry detail: %s", retried.detail()).isTrue();
    assertThat(retried.job().externalPostId()).isEqualTo("yt-video-1");
    assertThat(attemptRepository.listByJob(job.id()))
        .anyMatch(attempt -> "FAILED".equals(attempt.status()))
        .anyMatch(attempt -> "SUCCEEDED".equals(attempt.status()));
  }

  @Test
  void unrenderedProjectAndUnreachableMediaFailExplicitlyAndDisconnectRevokes() throws Exception {
    SocialAccount account = connectYouTubeAccount();
    Auth auth = loginAdmin();
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    UUID unrenderedProject = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO video_projects (id, workspace_id, title, production_status, aspect_ratio,"
                + " resolution, fps, manifest_revision, subtitle_style, brand_watermark, created_by,"
                + " created_at, updated_at) VALUES (?, ?, 'Unrendered', 'DRAFT', '9:16', '720p', 24,"
                + " 1, 'CAPTION_BLOCK', false, ?, ?, ?)")
        .params(unrenderedProject, workspaceId, adminUserId, now, now)
        .update();
    MvcResult noRender =
        mockMvc
            .perform(
                authed(post("/api/v1/publishing/jobs"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"videoProjectId\":\""
                            + unrenderedProject
                            + "\",\"socialAccountId\":\""
                            + account.id()
                            + "\",\"scheduledAt\":\""
                            + now.plusSeconds(3600)
                            + "\",\"requireApproval\":false}"))
            .andReturn();
    assertThat(noRender.getResponse().getStatus()).isEqualTo(409);
    assertThat(problemCode(noRender)).isEqualTo("VIDEO_NOT_RENDERED");

    UUID rendered = seedPublishedProject("Unreachable", false);
    PublishingJob job =
        jobService.create(
            adminUserId,
            workspaceId,
            new CreatePublishingJobCommand(
                rendered,
                account.id(),
                Instant.now().minusSeconds(10),
                "c",
                "t",
                "PRIVATE",
                false,
                "unreach-1"));
    PublishingJobService.PublishOutcome outcome = jobService.publishJob(job.id());
    assertThat(outcome.published()).isFalse();
    assertThat(outcome.job().status()).isEqualTo(PublishingStatus.FAILED);
    assertThat(outcome.job().lastError()).contains("MEDIA_NOT_PUBLICLY_REACHABLE");

    mockMvc
        .perform(authed(delete("/api/v1/social/accounts/" + account.id()), auth, true))
        .andExpect(status().isNoContent());
    assertThat(accountRepository.findById(account.id())).isEmpty();
  }

  // ---- more tests ----

}
