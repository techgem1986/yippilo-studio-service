package com.yippilo.studio.boot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.provider.ModelRoutingService;
import com.yippilo.studio.application.provider.ModelRoutingService.TaskMappingCommand;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.ProviderHubService.AddCredentialCommand;
import com.yippilo.studio.application.provider.ProviderHubService.RegisterProviderCommand;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 5 gate: media uploads, SeaweedFS S3 object storage, signed downloads, provenance,
 * capability-backed generation (images, narration, music, transcription/subtitles), immutable
 * versions, regeneration, budget admission, SSE job progress, stale-job recovery and tenant
 * isolation. External providers are deterministic WireMock stubs; no paid provider is called. Media
 * generation dispatches over RabbitMQ, so the listener is enabled for this context.
 */
@Tag("integration")
@Tag("phase-5")
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=true")
class MediaAssetIT extends AbstractIntegrationTest {
  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";
  private static final String RAW_API_KEY = "sk-live-media-secret-12345678";
  private static final byte[] PNG =
      Base64.getDecoder()
          .decode(
              "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
  private static final String PNG_BASE64 =
      "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";
  private static final String OPENAI_MODELS_JSON =
      "{\"object\":\"list\",\"data\":[{\"id\":\"gpt-4o-mini\"},{\"id\":\"dall-e-3\"}]}";
  private static final String IMAGE_JSON =
      "{\"created\":1,\"data\":[{\"b64_json\":\"" + PNG_BASE64 + "\"}]}";
  private static final String ELEVEN_MODELS_JSON =
      "[{\"model_id\":\"eleven_multilingual_v2\",\"name\":\"Eleven Multilingual v2\","
          + "\"can_do_text_to_speech\":\"true\"}]";
  private static final String DEEPGRAM_MODELS_JSON =
      "{\"stt\":[{\"name\":\"nova-3\",\"canonical_name\":\"nova-3\"}],"
          + "\"tts\":[{\"name\":\"aura-asteria-en\",\"canonical_name\":\"aura-asteria-en\"}]}";
  private static final String DEEPGRAM_LISTEN_JSON =
      "{\"results\":{\"channels\":[{\"alternatives\":[{\"transcript\":\"Hello from audio\"}],"
          + "\"detected_language\":\"en\"}]},\"metadata\":{\"request_id\":\"dg-1\"}}";

  private static WireMockServer wireMock;

  private final JsonMapper json = JsonMapper.builder().build();
  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private ProviderHubService hubService;
  @Autowired private ModelRoutingService routingService;
  @Autowired private ProviderRepository providerRepository;
  @Autowired private JobService jobService;
  @Autowired private ObjectStoragePort objectStoragePort;

  private UUID adminUserId;
  private UUID workspaceId;
  private UUID providerId;
  private UUID imageModelId;

  @BeforeAll
  static void startWireMock() {
    wireMock = new WireMockServer(options().dynamicPort());
    wireMock.start();
  }

  @AfterAll
  static void stopWireMock() {
    wireMock.stop();
  }

  @BeforeEach
  void setUp() {
    wireMock.resetAll();
    stubProviders();
    adminUserId =
        jdbc.sql("SELECT id FROM users WHERE email = 'admin@yippilo.local'")
            .query(UUID.class)
            .single();
    workspaceId =
        workspaceService
            .create(
                adminUserId,
                "Media Library " + UUID.randomUUID(),
                WorkspaceType.LOCAL,
                "UTC",
                "USD")
            .id();
    String base = baseUrl("/stub-openai/v1");
    providerId =
        providerRepository
            .findByCode(workspaceId, "openai_compatible")
            .map(Provider::id)
            .orElseGet(() ->
                hubService
                    .registerProvider(
                        adminUserId,
                        workspaceId,
                        new RegisterProviderCommand(
                            "openai_compatible",
                            "Media stub",
                            "Test",
                            base,
                            "API_KEY",
                            List.of("TEXT", "IMAGE")))
                    .id());
    hubService.updateProvider(adminUserId, workspaceId, providerId, base, true);
    UUID credentialId =
        hubService
            .addCredential(
                adminUserId,
                workspaceId,
                new AddCredentialCommand(
                    providerId,
                    "media-key-" + UUID.randomUUID(),
                    BillingMode.BYOK,
                    RAW_API_KEY,
                    null))
            .credential()
            .id();
    hubService.validateCredential(adminUserId, workspaceId, credentialId);
    imageModelId =
        hubService.discoverModels(adminUserId, workspaceId, providerId).models().stream()
            .filter(model -> "dall-e-3".equals(model.externalModelId()))
            .findFirst()
            .orElseThrow()
            .id();
  }

  private String baseUrl(String path) {
    return "http://127.0.0.1:" + wireMock.port() + path;
  }

  private void stubProviders() {
    wireMock.stubFor(
        WireMock.get(urlPathEqualTo("/stub-openai/v1/models"))
            .willReturn(jsonResponse(OPENAI_MODELS_JSON)));
    wireMock.stubFor(
        WireMock.post(urlPathEqualTo("/stub-openai/v1/images/generations"))
            .willReturn(jsonResponse(IMAGE_JSON)));
    wireMock.stubFor(
        WireMock.get(urlPathEqualTo("/stub-elevenlabs/v1/user"))
            .willReturn(jsonResponse("{\"user_id\":\"user-1\"}")));
    wireMock.stubFor(
        WireMock.get(urlPathEqualTo("/stub-elevenlabs/v1/models"))
            .willReturn(jsonResponse(ELEVEN_MODELS_JSON)));
    wireMock.stubFor(
        WireMock.post(urlPathMatching("/stub-elevenlabs/v1/text-to-speech/.*"))
            .willReturn(audioResponse("ID3-narration-audio")));
    wireMock.stubFor(
        WireMock.post(urlPathEqualTo("/stub-elevenlabs/v1/music"))
            .willReturn(audioResponse("ID3-music-audio")));
    wireMock.stubFor(
        WireMock.get(urlPathEqualTo("/stub-deepgram/v1/projects"))
            .willReturn(jsonResponse("{\"projects\":[]}")));
    wireMock.stubFor(
        WireMock.get(urlPathEqualTo("/stub-deepgram/v1/models"))
            .willReturn(jsonResponse(DEEPGRAM_MODELS_JSON)));
    wireMock.stubFor(
        WireMock.post(urlPathMatching("/stub-deepgram/v1/listen.*"))
            .willReturn(jsonResponse(DEEPGRAM_LISTEN_JSON)));
  }

  private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder jsonResponse(
      String body) {
    return aResponse()
        .withStatus(200)
        .withHeader("Content-Type", "application/json")
        .withBody(body);
  }

  private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder audioResponse(
      String body) {
    return aResponse()
        .withStatus(200)
        .withHeader("Content-Type", "audio/mpeg")
        .withBody(body.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void uploadsValidatedMediaToSeaweedFsAndServesSignedDownload() throws Exception {
    Auth auth = login(ADMIN_EMAIL, ADMIN_PASSWORD);

    MvcResult upload =
        uploadFile(
            auth,
            workspaceId.toString(),
            "studio_poster.png",
            "image/png",
            PNG,
            "Studio poster",
            "CC0-1.0",
            "Local test fixture");
    assertThat(upload.getResponse().getStatus()).isEqualTo(201);
    JsonNode asset = body(upload);
    UUID assetId = UUID.fromString(asset.get("id").asText());
    assertThat(asset.get("kind").asText()).isEqualTo("IMAGE");
    assertThat(asset.get("source").asText()).isEqualTo("UPLOAD");
    assertThat(asset.get("contentType").asText()).isEqualTo("image/png");
    assertThat(asset.get("sizeBytes").asLong()).isEqualTo(PNG.length);
    assertThat(asset.get("currentVersion").asInt()).isEqualTo(1);
    assertThat(asset.get("licensing").asText()).isEqualTo("CC0-1.0");
    assertThat(asset.get("attribution").asText()).isEqualTo("Local test fixture");
    assertThat(asset.get("provenance").asText())
        .contains("Uploaded file studio_poster.png")
        .contains("license: CC0-1.0");

    Map<String, Object> versionRow =
        jdbc.sql(
                "SELECT object_key, checksum_sha256, metadata FROM media_asset_versions"
                    + " WHERE asset_id = ? AND version = 1")
            .param(assetId)
            .query()
            .singleRow();
    String objectKey = (String) versionRow.get("object_key");
    assertThat(objectKey).startsWith("workspaces/" + workspaceId + "/media/" + assetId + "/v1/");
    assertThat(objectKey).doesNotContain("..").endsWith(".png");
    assertThat(((String) versionRow.get("checksum_sha256")).trim()).isEqualTo(sha256Hex(PNG));
    assertThat(objectStoragePort.exists(objectKey)).isTrue();

    MvcResult listed =
        mockMvc
            .perform(
                authed(
                    get("/api/v1/media").param("kind", "IMAGE").param("q", "poster"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(listed).get("totalElements").asLong()).isEqualTo(1);
    assertThat(body(listed).get("items").get(0).get("id").asText()).isEqualTo(assetId.toString());

    MvcResult versions =
        mockMvc
            .perform(authed(get("/api/v1/media/" + assetId + "/versions"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode versionList = body(versions);
    assertThat(versionList.size()).isEqualTo(1);
    assertThat(versionList.get(0).get("checksumSha256").asText()).isEqualTo(sha256Hex(PNG));
    assertThat(versionList.get(0).get("metadata").get("originalFileName").asText())
        .isEqualTo("studio_poster.png");

    MvcResult download =
        mockMvc
            .perform(authed(get("/api/v1/media/" + assetId + "/download"), auth, false))
            .andExpect(status().isFound())
            .andReturn();
    String location = download.getResponse().getHeader("Location");
    assertThat(location).contains("/yippilo-media/" + objectKey).contains("X-Amz-Signature=");
    HttpResponse<byte[]> fetched =
        http.send(
            HttpRequest.newBuilder(URI.create(location)).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
    assertThat(fetched.statusCode()).isEqualTo(200);
    assertThat(fetched.body()).isEqualTo(PNG);

    mockMvc
        .perform(authed(delete("/api/v1/media/" + assetId), auth, true))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(authed(get("/api/v1/media/" + assetId), auth, false))
        .andExpect(status().isNotFound());
    assertThat(
            jdbc.sql("SELECT COUNT(*) FROM media_asset_versions WHERE asset_id = ?")
                .param(assetId)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(objectStoragePort.exists(objectKey)).isFalse();
  }

  @Test
  void rejectsInvalidUploadsAndEnforcesWorkspaceIsolationAndAdminRole() throws Exception {
    Auth auth = login(ADMIN_EMAIL, ADMIN_PASSWORD);

    MvcResult mismatch =
        uploadFile(
            auth, workspaceId.toString(), "poster.png", "application/pdf", PNG, null, null, null);
    assertThat(mismatch.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemCode(mismatch)).isEqualTo("MEDIA_CONTENT_TYPE_MISMATCH");

    MvcResult html =
        uploadFile(
            auth,
            workspaceId.toString(),
            "evil.html",
            "text/html",
            "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8),
            null,
            null,
            null);
    assertThat(html.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemCode(html)).isEqualTo("UNSUPPORTED_MEDIA_TYPE");

    byte[] oversized = new byte[1024 * 1024 + 16];
    System.arraycopy(PNG, 0, oversized, 0, PNG.length);
    MvcResult tooLarge =
        uploadFile(
            auth, workspaceId.toString(), "big.png", "image/png", oversized, null, null, null);
    assertThat(tooLarge.getResponse().getStatus()).isEqualTo(413);
    assertThat(problemCode(tooLarge)).isEqualTo("UPLOAD_TOO_LARGE");

    MvcResult traversal =
        uploadFile(
            auth, workspaceId.toString(), "../../etc/evil.png", "image/png", PNG, null, null, null);
    assertThat(traversal.getResponse().getStatus()).isEqualTo(201);
    JsonNode traversalAsset = body(traversal);
    UUID assetId = UUID.fromString(traversalAsset.get("id").asText());
    assertThat(traversalAsset.get("label").asText()).isEqualTo("evil");
    String objectKey =
        jdbc.sql("SELECT object_key FROM media_asset_versions WHERE asset_id = ?")
            .param(assetId)
            .query(String.class)
            .single();
    assertThat(objectKey)
        .startsWith("workspaces/" + workspaceId + "/media/" + assetId + "/")
        .doesNotContain("evil")
        .doesNotContain("..");

    assertThat(mockMvc.perform(get("/api/v1/media")).andReturn().getResponse().getStatus())
        .isEqualTo(401);

    UUID otherWorkspace =
        workspaceService
            .create(
                adminUserId, "Other Media " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD")
            .id();
    mockMvc
        .perform(authed(get("/api/v1/media/" + assetId), auth, false, otherWorkspace.toString()))
        .andExpect(status().isNotFound());
    mockMvc
        .perform(
            authed(
                get("/api/v1/media/" + assetId + "/download"),
                auth,
                false,
                otherWorkspace.toString()))
        .andExpect(status().isNotFound());

    String memberEmail = "media-member-" + UUID.randomUUID() + "@yippilo.local";
    createUserRaw(memberEmail, "Media Member");
    workspaceService.upsertMember(workspaceId, adminUserId, memberEmail, UserRole.MEMBER);
    Auth memberAuth = login(memberEmail, "member-pass-12345");
    mockMvc.perform(authed(get("/api/v1/media"), memberAuth, false)).andExpect(status().isOk());
    MvcResult denied =
        mockMvc
            .perform(authed(delete("/api/v1/media/" + assetId), memberAuth, true))
            .andExpect(status().isForbidden())
            .andReturn();
    assertThat(problemCode(denied)).isEqualTo("ADMIN_ROLE_REQUIRED");
  }

  @Test
  void generatesImagesWithProvenanceIdempotencyAndImmutableVersions() throws Exception {
    routingService.updateMapping(
        adminUserId,
        workspaceId,
        new TaskMappingCommand("IMAGE_GENERATION", imageModelId, null, 30, 0));
    Auth auth = login(ADMIN_EMAIL, ADMIN_PASSWORD);

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("prompt", "E2E robot poster");
    payload.put("width", 512);
    payload.put("height", 512);
    payload.put("idempotencyKey", "img-1");
    MvcResult generated =
        mockMvc
            .perform(
                authed(post("/api/v1/media/images/generate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(payload)))
            .andExpect(status().isAccepted())
            .andReturn();
    JsonNode job = awaitJob(auth, body(generated));
    assertThat(job.get("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(job.get("progress").asInt()).isEqualTo(100);
    UUID assetId = UUID.fromString(job.get("entityId").asText());
    UUID jobId = UUID.fromString(job.get("id").asText());

    JsonNode asset =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + assetId), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(asset.get("kind").asText()).isEqualTo("IMAGE");
    assertThat(asset.get("source").asText()).isEqualTo("AI");
    assertThat(asset.get("providerId").asText()).isEqualTo(providerId.toString());
    assertThat(asset.get("modelId").asText()).isEqualTo(imageModelId.toString());
    assertThat(asset.get("contentType").asText()).isEqualTo("image/png");
    assertThat(asset.get("sizeBytes").asLong()).isEqualTo(PNG.length);
    assertThat(asset.get("width").asInt()).isEqualTo(512);
    assertThat(asset.get("height").asInt()).isEqualTo(512);
    assertThat(asset.get("costType").asText()).isEqualTo("ESTIMATED");
    assertThat(asset.get("provenance").asText())
        .contains("Generated image")
        .contains("source: AI")
        .contains("prompt: E2E robot poster");
    assertThat(asset.get("licensing").asText()).contains("provider terms");

    JsonNode versions =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + assetId + "/versions"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(versions.size()).isEqualTo(1);
    assertThat(versions.get(0).get("metadata").get("composedPrompt").asText())
        .contains("E2E robot poster");
    assertThat(versions.get(0).get("metadata").get("task").asText()).isEqualTo("IMAGE_GENERATION");
    String v1Key = versions.get(0).get("objectKey").asText();
    assertThat(objectStoragePort.exists(v1Key)).isTrue();
    assertThat(imageCalls()).isEqualTo(1);

    MvcResult replay =
        mockMvc
            .perform(
                authed(post("/api/v1/media/images/generate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(payload)))
            .andExpect(status().isAccepted())
            .andReturn();
    assertThat(body(replay).get("id").asText()).isEqualTo(jobId.toString());
    assertThat(imageCalls()).isEqualTo(1);

    MvcResult sse =
        mockMvc
            .perform(authed(get("/api/v1/jobs/" + jobId + "/events"), auth, false))
            .andExpect(request().asyncStarted())
            .andReturn();
    sse.getAsyncResult(10_000);
    MvcResult streamed = mockMvc.perform(asyncDispatch(sse)).andReturn();
    assertThat(streamed.getResponse().getContentAsString())
        .contains("event:job")
        .contains("\"status\":\"SUCCEEDED\"");

    MvcResult regenerated =
        mockMvc
            .perform(
                authed(post("/api/v1/media/" + assetId + "/regenerate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"idempotencyKey\":\"regen-1\"}"))
            .andExpect(status().isAccepted())
            .andReturn();
    JsonNode regenJob = awaitJob(auth, body(regenerated));
    assertThat(regenJob.get("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(regenJob.get("entityId").asText()).isEqualTo(assetId.toString());
    assertThat(imageCalls()).isEqualTo(2);

    JsonNode updated =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + assetId), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(updated.get("currentVersion").asInt()).isEqualTo(2);
    assertThat(updated.get("provenance").asText()).contains("Regenerated image");
    JsonNode updatedVersions =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + assetId + "/versions"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(updatedVersions.size()).isEqualTo(2);
    assertThat(updatedVersions.get(0).get("version").asInt()).isEqualTo(2);
    assertThat(updatedVersions.get(1).get("version").asInt()).isEqualTo(1);
    assertThat(updatedVersions.get(1).get("objectKey").asText()).isEqualTo(v1Key);
    assertThat(updatedVersions.get(1).get("checksumSha256").asText()).isEqualTo(sha256Hex(PNG));
    assertThat(objectStoragePort.exists(v1Key)).isTrue();
    assertThat(objectStoragePort.exists(updatedVersions.get(0).get("objectKey").asText())).isTrue();
    assertThat(updatedVersions.get(0).get("objectKey").asText()).isNotEqualTo(v1Key);

    UUID uploadId =
        UUID.fromString(
            body(uploadFile(
                    auth,
                    workspaceId.toString(),
                    "upload.png",
                    "image/png",
                    PNG,
                    "Uploaded asset",
                    null,
                    null))
                .get("id")
                .asText());
    MvcResult notRegenerable =
        mockMvc
            .perform(
                authed(post("/api/v1/media/" + uploadId + "/regenerate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"))
            .andExpect(status().isConflict())
            .andReturn();
    assertThat(problemCode(notRegenerable)).isEqualTo("ASSET_NOT_REGENERABLE");
  }

  @Test
  void blocksMediaGenerationWhenBudgetIsExhaustedAndRecoversStaleJobs() throws Exception {
    routingService.updateMapping(
        adminUserId,
        workspaceId,
        new TaskMappingCommand("IMAGE_GENERATION", imageModelId, null, 30, 0));
    Auth auth = login(ADMIN_EMAIL, ADMIN_PASSWORD);
    mockMvc
        .perform(
            authed(put("/api/v1/billing/budgets"), auth, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"scope\":\"WORKSPACE\",\"period\":\"MONTHLY\",\"amount\":0.01,"
                        + "\"currency\":\"USD\"}"))
        .andExpect(status().isOk());

    // Without pricing metadata the estimated cost is unknown and a budget refuses the call.
    MvcResult unknownCost =
        mockMvc
            .perform(
                authed(post("/api/v1/media/images/generate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"prompt\":\"Unknown cost image\",\"idempotencyKey\":\"cost-unknown\"}"))
            .andExpect(status().isAccepted())
            .andReturn();
    JsonNode unknownCostJob = awaitJob(auth, body(unknownCost));
    assertThat(unknownCostJob.get("status").asText()).isEqualTo("FAILED");
    assertThat(unknownCostJob.get("error").asText()).isEqualTo("COST_UNKNOWN_FOR_BUDGET");
    assertThat(imageCalls()).isZero();

    jdbc.sql("UPDATE provider_models SET pricing_metadata = ?::jsonb WHERE id = ?")
        .params("{\"perImage\":0.05,\"currency\":\"USD\"}", imageModelId)
        .update();
    MvcResult blocked =
        mockMvc
            .perform(
                authed(post("/api/v1/media/images/generate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"prompt\":\"Too expensive\",\"idempotencyKey\":\"budget-block\"}"))
            .andExpect(status().isAccepted())
            .andReturn();
    JsonNode blockedJob = awaitJob(auth, body(blocked));
    assertThat(blockedJob.get("status").asText()).isEqualTo("FAILED");
    assertThat(blockedJob.get("error").asText()).isEqualTo("BUDGET_EXHAUSTED");
    assertThat(imageCalls()).isZero();
    Map<String, Object> failedJob =
        jdbc.sql(
                "SELECT id, status, error_detail FROM background_jobs"
                    + " WHERE workspace_id = ? AND job_type = 'IMAGE_GENERATION'"
                    + " ORDER BY created_at DESC LIMIT 1")
            .param(workspaceId)
            .query()
            .singleRow();
    assertThat(failedJob.get("status")).isEqualTo("FAILED");
    assertThat(failedJob.get("error_detail")).isEqualTo("BUDGET_EXHAUSTED");

    UUID staleId = UUID.randomUUID();
    OffsetDateTime old = OffsetDateTime.now(ZoneOffset.UTC).minusHours(2);
    jdbc.sql(
            "INSERT INTO background_jobs (id, workspace_id, job_type, queue, status, progress,"
                + " entity_id, idempotency_key, message, error_detail, attempts, created_at,"
                + " updated_at) VALUES (?, ?, 'IMAGE_GENERATION', 'media-generation', 'RUNNING',"
                + " 25, NULL, ?, NULL, NULL, 1, ?, ?)")
        .params(staleId, workspaceId, "IMAGE_GENERATION:" + workspaceId + ":stale-1", old, old)
        .update();
    int recovered = jobService.recoverStaleRunning(Instant.now().minusSeconds(3600), null);
    assertThat(recovered).isGreaterThanOrEqualTo(1);
    Map<String, Object> stale =
        jdbc.sql("SELECT status, error_detail FROM background_jobs WHERE id = ?")
            .param(staleId)
            .query()
            .singleRow();
    assertThat(stale.get("status")).isEqualTo("FAILED");
    assertThat(stale.get("error_detail")).isEqualTo("JOB_ABANDONED");

    UUID otherWorkspace =
        workspaceService
            .create(
                adminUserId,
                "Other Media Jobs " + UUID.randomUUID(),
                WorkspaceType.LOCAL,
                "UTC",
                "USD")
            .id();
    mockMvc
        .perform(
            authed(
                get("/api/v1/jobs/" + failedJob.get("id") + "/events"),
                auth,
                false,
                otherWorkspace.toString()))
        .andExpect(status().isNotFound());
  }

  @Test
  void generatesNarrationAndMusicThroughRoutedProviders() throws Exception {
    Map<String, UUID> elevenModels = configureProvider("elevenlabs", "/stub-elevenlabs/v1");
    UUID elevenProviderId =
        providerRepository.findByCode(workspaceId, "elevenlabs").orElseThrow().id();
    routingService.updateMapping(
        adminUserId,
        workspaceId,
        new TaskMappingCommand(
            "VOICE_GENERATION", elevenModels.get("eleven_multilingual_v2"), null, 30, 0));
    routingService.updateMapping(
        adminUserId,
        workspaceId,
        new TaskMappingCommand("MUSIC_GENERATION", elevenModels.get("music_v1"), null, 30, 0));
    Auth auth = login(ADMIN_EMAIL, ADMIN_PASSWORD);

    Map<String, Object> narrationPayload = audioPayload("AUDIO", "voice-1");
    narrationPayload.put("text", "Hello from the narration studio");
    narrationPayload.put("voice", "aria");
    JsonNode narrationJob = generateAudio(auth, narrationPayload);
    assertThat(narrationJob.get("status").asText()).isEqualTo("SUCCEEDED");
    UUID narrationId = UUID.fromString(narrationJob.get("entityId").asText());

    JsonNode narrationAsset =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + narrationId), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(narrationAsset.get("kind").asText()).isEqualTo("AUDIO");
    assertThat(narrationAsset.get("source").asText()).isEqualTo("AI");
    assertThat(narrationAsset.get("contentType").asText()).isEqualTo("audio/mpeg");
    assertThat(narrationAsset.get("providerId").asText()).isEqualTo(elevenProviderId.toString());
    assertThat(narrationAsset.get("costUsd").asDouble()).isGreaterThan(0.0);
    assertThat(narrationAsset.get("costType").asText()).isEqualTo("ESTIMATED");
    assertThat(narrationAsset.get("provenance").asText())
        .contains("Generated narration")
        .contains("source: AI");

    JsonNode narrationVersions =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + narrationId + "/versions"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(narrationVersions.get(0).get("metadata").get("task").asText())
        .isEqualTo("VOICE_GENERATION");
    assertThat(narrationVersions.get(0).get("metadata").get("text").asText())
        .isEqualTo("Hello from the narration studio");
    assertThat(narrationVersions.get(0).get("metadata").get("voice").asText()).isEqualTo("aria");

    Map<String, Object> musicPayload = audioPayload("MUSIC", "music-1");
    musicPayload.put("prompt", "upbeat synth");
    musicPayload.put("durationSeconds", 10);
    JsonNode musicJob = generateAudio(auth, musicPayload);
    assertThat(musicJob.get("status").asText()).isEqualTo("SUCCEEDED");
    UUID musicId = UUID.fromString(musicJob.get("entityId").asText());
    JsonNode musicAsset =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + musicId), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(musicAsset.get("kind").asText()).isEqualTo("MUSIC");
    assertThat(musicAsset.get("durationSeconds").asDouble()).isEqualTo(10.0);
    assertThat(musicAsset.get("provenance").asText()).contains("Generated background music");

    assertThat(
            jdbc.sql(
                    "SELECT unit FROM generation_usage WHERE workspace_id = ?"
                        + " AND task = 'VOICE_GENERATION' AND status = 'SUCCEEDED'")
                .param(workspaceId)
                .query(String.class)
                .list())
        .contains("character");
    assertThat(
            jdbc.sql(
                    "SELECT unit FROM generation_usage WHERE workspace_id = ?"
                        + " AND task = 'MUSIC_GENERATION' AND status = 'SUCCEEDED'")
                .param(workspaceId)
                .query(String.class)
                .list())
        .contains("second");
    assertThat(
            jdbc.sql(
                    "SELECT quantity FROM generation_usage WHERE workspace_id = ?"
                        + " AND task = 'MUSIC_GENERATION' AND status = 'SUCCEEDED'")
                .param(workspaceId)
                .query(BigDecimal.class)
                .list()
                .get(0))
        .isEqualByComparingTo("10");
  }

  @Test
  void generatesSubtitlesFromAudioTranscriptionAndFromProvidedText() throws Exception {
    Map<String, UUID> elevenModels = configureProvider("elevenlabs", "/stub-elevenlabs/v1");
    Map<String, UUID> deepgramModels = configureProvider("deepgram", "/stub-deepgram/v1");
    UUID deepgramProviderId =
        providerRepository.findByCode(workspaceId, "deepgram").orElseThrow().id();
    routingService.updateMapping(
        adminUserId,
        workspaceId,
        new TaskMappingCommand(
            "VOICE_GENERATION", elevenModels.get("eleven_multilingual_v2"), null, 30, 0));
    routingService.updateMapping(
        adminUserId,
        workspaceId,
        new TaskMappingCommand("SPEECH_TO_TEXT", deepgramModels.get("nova-3"), null, 30, 0));
    Auth auth = login(ADMIN_EMAIL, ADMIN_PASSWORD);

    Map<String, Object> narrationPayload = audioPayload("AUDIO", "voice-sub-1");
    narrationPayload.put("text", "Hello from the narration studio");
    narrationPayload.put("voice", "aria");
    JsonNode narrationJob = generateAudio(auth, narrationPayload);
    UUID audioAssetId = UUID.fromString(narrationJob.get("entityId").asText());

    Map<String, Object> subtitlePayload = audioPayload("SUBTITLE", "sub-1");
    subtitlePayload.put("assetId", audioAssetId.toString());
    subtitlePayload.put("language", "en");
    JsonNode subtitleJob = generateAudio(auth, subtitlePayload);
    assertThat(subtitleJob.get("status").asText()).isEqualTo("SUCCEEDED");
    UUID subtitleId = UUID.fromString(subtitleJob.get("entityId").asText());

    JsonNode subtitleAsset =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + subtitleId), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(subtitleAsset.get("kind").asText()).isEqualTo("SUBTITLE");
    assertThat(subtitleAsset.get("source").asText()).isEqualTo("AI");
    assertThat(subtitleAsset.get("contentType").asText()).isEqualTo("application/x-subrip");
    assertThat(subtitleAsset.get("providerId").asText()).isEqualTo(deepgramProviderId.toString());
    assertThat(subtitleAsset.get("costUsd").asDouble()).isGreaterThan(0.0);
    assertThat(subtitleAsset.get("provenance").asText())
        .contains("Generated subtitles from audio transcription");

    JsonNode subtitleVersions =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + subtitleId + "/versions"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(subtitleVersions.get(0).get("metadata").get("task").asText())
        .isEqualTo("SPEECH_TO_TEXT");
    assertThat(subtitleVersions.get(0).get("metadata").get("sourceAssetId").asText())
        .isEqualTo(audioAssetId.toString());
    assertThat(subtitleVersions.get(0).get("metadata").get("transcript").asText())
        .isEqualTo("Hello from audio");

    String srt = fetchDownloadedText(auth, subtitleId);
    assertThat(srt).startsWith("1\n00:00:00,000 --> ").contains("Hello from audio");

    long deepgramCallsBefore =
        wireMock.findAll(postRequestedFor(urlPathMatching("/stub-deepgram/v1/listen.*"))).size();
    Map<String, Object> textPayload = audioPayload("SUBTITLE", "sub-text-1");
    textPayload.put("text", "First line here. Second line here!");
    JsonNode textJob = generateAudio(auth, textPayload);
    assertThat(textJob.get("status").asText()).isEqualTo("SUCCEEDED");
    UUID textSubtitleId = UUID.fromString(textJob.get("entityId").asText());
    JsonNode textAsset =
        body(
            mockMvc
                .perform(authed(get("/api/v1/media/" + textSubtitleId), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(textAsset.get("kind").asText()).isEqualTo("SUBTITLE");
    assertThat(textAsset.get("providerId").isNull()).isTrue();
    assertThat(textAsset.get("costUsd").asDouble()).isZero();
    assertThat(textAsset.get("provenance").asText()).contains("no AI provider was called");
    String localSrt = fetchDownloadedText(auth, textSubtitleId);
    assertThat(localSrt).contains("First line here.").contains("Second line here!");
    assertThat(
            wireMock
                .findAll(postRequestedFor(urlPathMatching("/stub-deepgram/v1/listen.*")))
                .size())
        .isEqualTo(deepgramCallsBefore);

    MvcResult invalidKind =
        mockMvc
            .perform(
                authed(post("/api/v1/media/audio/generate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"kind\":\"NOPE\",\"prompt\":\"x\"}"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertThat(problemCode(invalidKind)).isEqualTo("INVALID_MEDIA_KIND");

    MvcResult missingSource =
        mockMvc
            .perform(
                authed(post("/api/v1/media/audio/generate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"kind\":\"SUBTITLE\"}"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertThat(problemCode(missingSource)).isEqualTo("SUBTITLE_SOURCE_REQUIRED");
  }

  private record Csrf(String cookie, String token) {}

  private record Auth(String sessionCookie, Csrf csrf) {}

  private Auth login(String email, String password) throws Exception {
    MvcResult session =
        mockMvc.perform(get("/api/v1/auth/session")).andExpect(status().isOk()).andReturn();
    JsonNode sessionBody = json.readTree(session.getResponse().getContentAsString());
    Cookie xsrf = session.getResponse().getCookie("XSRF-TOKEN");
    assertThat(xsrf).isNotNull();
    Csrf csrf = new Csrf(xsrf.getValue(), sessionBody.get("csrfToken").asText());
    MvcResult result =
        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .cookie(new Cookie("XSRF-TOKEN", csrf.cookie()))
                    .header("X-XSRF-TOKEN", csrf.token())
                    .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
            .andReturn();
    assertThat(result.getResponse().getStatus())
        .as("login: %s", result.getResponse().getContentAsString())
        .isEqualTo(200);
    Cookie sessionCookie = result.getResponse().getCookie("YIPPILO_SESSION");
    assertThat(sessionCookie).isNotNull();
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

  private UUID createUserRaw(String email, String displayName) {
    UUID id = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, role, status,"
                + " email_verified, preferences, failed_login_attempts, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, 'MEMBER', 'ACTIVE', true, '{}'::jsonb, 0, ?, ?)")
        .params(id, email, passwordEncoder.encode("member-pass-12345"), displayName, now, now)
        .update();
    return id;
  }

  private MvcResult uploadFile(
      Auth auth,
      String workspaceHeader,
      String fileName,
      String contentType,
      byte[] content,
      String label,
      String license,
      String attribution)
      throws Exception {
    var builder =
        multipart("/api/v1/media/upload")
            .file(new MockMultipartFile("file", fileName, contentType, content));
    if (label != null) {
      builder.param("label", label);
    }
    if (license != null) {
      builder.param("license", license);
    }
    if (attribution != null) {
      builder.param("attribution", attribution);
    }
    builder
        .cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()))
        .cookie(new Cookie("XSRF-TOKEN", auth.csrf().cookie()))
        .header("X-XSRF-TOKEN", auth.csrf().token())
        .header("X-Workspace-Id", workspaceHeader);
    return mockMvc.perform(builder).andReturn();
  }

  private static String sha256Hex(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  private int imageCalls() {
    return wireMock
        .findAll(postRequestedFor(urlPathEqualTo("/stub-openai/v1/images/generations")))
        .size();
  }

  private Map<String, UUID> configureProvider(String providerCode, String basePath) {
    Provider provider = providerRepository.findByCode(workspaceId, providerCode).orElseThrow();
    hubService.updateProvider(adminUserId, workspaceId, provider.id(), baseUrl(basePath), true);
    UUID credentialId =
        hubService
            .addCredential(
                adminUserId,
                workspaceId,
                new AddCredentialCommand(
                    provider.id(),
                    providerCode + "-key-" + UUID.randomUUID(),
                    BillingMode.BYOK,
                    RAW_API_KEY,
                    null))
            .credential()
            .id();
    hubService.validateCredential(adminUserId, workspaceId, credentialId);
    Map<String, UUID> models = new LinkedHashMap<>();
    hubService
        .discoverModels(adminUserId, workspaceId, provider.id())
        .models()
        .forEach(model -> models.put(model.externalModelId(), model.id()));
    return models;
  }

  private static Map<String, Object> audioPayload(String kind, String idempotencyKey) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("kind", kind);
    payload.put("idempotencyKey", idempotencyKey);
    return payload;
  }

  private JsonNode awaitJob(Auth auth, JsonNode initial) throws Exception {
    String jobId = initial.get("id").asText();
    JsonNode[] latest = new JsonNode[] {initial};
    await()
        .atMost(Duration.ofSeconds(30))
        .pollInterval(Duration.ofMillis(100))
        .until(() -> {
          MvcResult res =
              mockMvc.perform(authed(get("/api/v1/jobs/" + jobId), auth, false)).andReturn();
          latest[0] = body(res);
          String status = latest[0].get("status").asText();
          return "SUCCEEDED".equals(status)
              || "FAILED".equals(status)
              || "CANCELLED".equals(status);
        });
    return latest[0];
  }

  private JsonNode generateAudio(Auth auth, Map<String, Object> payload) throws Exception {
    JsonNode queued =
        body(
            mockMvc
                .perform(
                    authed(post("/api/v1/media/audio/generate"), auth, true)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(payload)))
                .andExpect(status().isAccepted())
                .andReturn());
    return awaitJob(auth, queued);
  }

  private String fetchDownloadedText(Auth auth, UUID assetId) throws Exception {
    MvcResult download =
        mockMvc
            .perform(authed(get("/api/v1/media/" + assetId + "/download"), auth, false))
            .andExpect(status().isFound())
            .andReturn();
    String location = download.getResponse().getHeader("Location");
    HttpResponse<byte[]> fetched =
        http.send(
            HttpRequest.newBuilder(URI.create(location)).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
    assertThat(fetched.statusCode()).isEqualTo(200);
    return new String(fetched.body(), StandardCharsets.UTF_8);
  }
}
