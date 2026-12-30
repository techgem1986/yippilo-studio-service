package com.yippilo.studio.boot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.provider.ModelRoutingService;
import com.yippilo.studio.application.provider.ModelRoutingService.TaskMappingCommand;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.ProviderHubService.AddCredentialCommand;
import com.yippilo.studio.application.provider.ProviderHubService.RegisterProviderCommand;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.ArrayList;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 4 gate: content studio persistence and provider-routed generation against real PostgreSQL
 * 19 and a WireMock OpenAI-compatible stub (no paid provider is called). Topic and script
 * generation dispatch over RabbitMQ, so the listener is enabled for this context.
 */
@Tag("integration")
@Tag("phase-4")
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=true")
class ContentStudioIT extends AbstractIntegrationTest {

  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";
  private static final String RAW_API_KEY = "sk-live-content-secret-12345678";
  private static final String MODELS_JSON =
      "{\"object\":\"list\",\"data\":[{\"id\":\"gpt-4o-mini\"}]}";
  private static final String PRICING_JSON =
      "{\"inputPer1k\":1.0,\"outputPer1k\":2.0,\"currency\":\"USD\"}";
  private static final String TOPIC_MARKER = "TITLE | ANGLE | SCORE";
  private static final String SCRIPT_MARKER = "Begin the response with [HOOK]";
  private static final String REWRITE_MARKER = "Rewrite the script below";
  private static final String HOOK_MARKER = "alternative opening hook";
  private static final String METADATA_MARKER = "[YOUTUBE]";

  private static final String TOPICS_OUTPUT =
      """
      Here are your ideas:
      Topic alpha | Data story | 88
      Topic beta | Contrarian | 74
      topic alpha | Duplicate angle | 50
      Topic gamma | Actionable | 91
      Topic delta | News hook | 65
      """;

  private static final String SCRIPT_OUTPUT =
      """
      [HOOK]
      Stop scrolling: this is the part everyone skips.

      [SCENE 1]
      Most buyers compare the sticker price and stop there. The real cost hides in the extras.

      [SCENE 2]
      Three signals to check before you commit to anything.

      [CTA]
      Follow for the next brief — same time tomorrow.
      """;

  private static final String REWRITE_OUTPUT =
      """
      [HOOK]
      Nobody talks about the hidden line item.

      [SCENE 1]
      The sticker price is only the opening bid.

      [CTA]
      Save this before your next purchase.
      """;

  private static final String METADATA_OUTPUT =
      """
      [YOUTUBE]
      title: The hidden cost of cheap gear
      description: A 60-second breakdown of the real price.
      tags: tech, buying guide
      [FACEBOOK]
      title: Cheap gear trap
      description: Facebook cut of the script.
      [INSTAGRAM]
      caption: Cheap gear? Watch this first.
      hashtags: #tech #shopping
      """;

  private static WireMockServer wireMock;

  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private ProviderHubService hubService;
  @Autowired private ModelRoutingService routingService;
  @Autowired private ProviderRepository providerRepository;
  @Autowired private ScriptService scriptService;

  private UUID adminUserId;
  private UUID workspaceId;
  private UUID projectId;
  private UUID providerId;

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
    adminUserId =
        jdbc.sql("SELECT id FROM users WHERE email = 'admin@yippilo.local'")
            .query(UUID.class)
            .single();
    Workspace workspace =
        workspaceService.create(
            adminUserId, "Content Studio " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD");
    workspaceId = workspace.id();
    projectId = workspaceService.listProjects(workspaceId, adminUserId).get(0).id();
    stubModelsOk();
    String base = "http://127.0.0.1:" + wireMock.port() + "/v1";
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
                            "Content Studio stub",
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
                    "content-key-" + UUID.randomUUID(),
                    BillingMode.BYOK,
                    RAW_API_KEY,
                    null))
            .credential()
            .id();
    hubService.validateCredential(adminUserId, workspaceId, credentialId);
    var discovery = hubService.discoverModels(adminUserId, workspaceId, providerId);
    UUID modelId =
        discovery.models().stream()
            .filter(model -> "gpt-4o-mini".equals(model.externalModelId()))
            .findFirst()
            .orElseThrow()
            .id();
    jdbc.sql("UPDATE provider_models SET pricing_metadata = ?::jsonb WHERE id = ?")
        .params(PRICING_JSON, modelId)
        .update();
    routingService.updateMapping(
        adminUserId, workspaceId, new TaskMappingCommand("TOPIC_IDEATION", modelId, null, 30, 0));
    routingService.updateMapping(
        adminUserId,
        workspaceId,
        new TaskMappingCommand("SCRIPT_GENERATION", modelId, null, 30, 0));
  }

  private record Csrf(String cookie, String token) {}

  private record Auth(String sessionCookie, Csrf csrf) {}

  private Auth loginAdmin() throws Exception {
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
                    .content(
                        "{\"email\":\""
                            + ADMIN_EMAIL
                            + "\",\"password\":\""
                            + ADMIN_PASSWORD
                            + "\"}"))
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

  private void stubChat(String marker, String output) throws Exception {
    wireMock.stubFor(
        WireMock.post(urlPathEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(marker))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(chatJson(output))));
  }

  private StubMapping stubChatFailure(String marker) {
    return wireMock.stubFor(
        WireMock.post(urlPathEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(marker))
            .atPriority(1)
            .willReturn(
                aResponse()
                    .withStatus(503)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"error\":{\"message\":\"stub unavailable\"}}")));
  }

  private String chatJson(String content) throws Exception {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("id", "chatcmpl-content");
    response.put(
        "choices",
        List.of(Map.of("index", 0, "message", Map.of("role", "assistant", "content", content))));
    response.put("usage", Map.of("prompt_tokens", 20, "completion_tokens", 12));
    return json.writeValueAsString(response);
  }

  private void stubModelsOk() {
    wireMock.stubFor(
        WireMock.get(urlPathEqualTo("/v1/models"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(MODELS_JSON)));
  }

  private int chatCalls() {
    return wireMock.findAll(postRequestedFor(urlPathEqualTo("/v1/chat/completions"))).size();
  }

  private Map<String, Object> seriesPayload(String name) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("projectId", projectId.toString());
    payload.put("name", name);
    payload.put("nicheName", "AI & Consumer Tech");
    payload.put("language", "English");
    payload.put("tone", "Conversational");
    payload.put("audience", "Tech-curious professionals");
    payload.put("targetDurationSeconds", 60);
    payload.put("aspectRatio", "9:16");
    payload.put("visualStyle", "Cinematic");
    payload.put("narrationVoice", "Serena · English (warm)");
    payload.put("approvalMode", "REVIEW_BEFORE_PUBLISH");
    payload.put(
        "schedule",
        Map.of("frequency", "WEEKLY", "daysOfWeek", List.of(1, 3, 5), "timeOfDay", "09:00"));
    payload.put("budget", Map.of("dailyLimit", 5, "monthlyLimit", 100, "currency", "USD"));
    return payload;
  }

  private JsonNode createSeries(Auth auth, String name) throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                authed(post("/api/v1/series"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(seriesPayload(name))))
            .andExpect(status().isCreated())
            .andReturn();
    return body(result);
  }

  private JsonNode awaitJob(Auth auth, JsonNode initial) throws Exception {
    String jobId = initial.get("id").asText();
    JsonNode[] latest = new JsonNode[] {initial};
    await()
        .atMost(Duration.ofSeconds(30))
        .pollInterval(Duration.ofMillis(100))
        .until(() -> {
          MvcResult res = getAs(auth, "/api/v1/jobs/" + jobId);
          latest[0] = body(res);
          String status = latest[0].get("status").asText();
          return "SUCCEEDED".equals(status)
              || "FAILED".equals(status)
              || "CANCELLED".equals(status);
        });
    return latest[0];
  }

  private JsonNode generateTopics(Auth auth, UUID seriesId, Integer count, String key)
      throws Exception {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("seriesId", seriesId.toString());
    if (count != null) {
      payload.put("count", count);
    }
    if (key != null) {
      payload.put("idempotencyKey", key);
    }
    MvcResult result =
        mockMvc
            .perform(
                authed(post("/api/v1/topics/generate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(payload)))
            .andExpect(status().isAccepted())
            .andReturn();
    return awaitJob(auth, body(result));
  }

  private JsonNode generateScript(Auth auth, String topicId, String key) throws Exception {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("topicId", topicId);
    if (key != null) {
      payload.put("idempotencyKey", key);
    }
    MvcResult result =
        mockMvc
            .perform(
                authed(post("/api/v1/scripts/generate"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(payload)))
            .andExpect(status().isAccepted())
            .andReturn();
    return awaitJob(auth, body(result));
  }

  private UUID secondWorkspaceId() {
    return workspaceService
        .create(
            adminUserId, "Other Workspace " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD")
        .id();
  }

  private MvcResult postAs(Auth auth, String path, Object payload) throws Exception {
    return mockMvc
        .perform(
            authed(post(path), auth, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(payload)))
        .andReturn();
  }

  private MvcResult putAs(Auth auth, String path, Object payload) throws Exception {
    return mockMvc
        .perform(
            authed(put(path), auth, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(payload)))
        .andReturn();
  }

  private MvcResult deleteAs(Auth auth, String path) throws Exception {
    return mockMvc.perform(authed(delete(path), auth, true)).andReturn();
  }

  private MvcResult getAs(Auth auth, String path) throws Exception {
    return mockMvc.perform(authed(get(path), auth, false)).andReturn();
  }

  private MvcResult getAs(Auth auth, String path, String workspaceHeader) throws Exception {
    return mockMvc.perform(authed(get(path), auth, false, workspaceHeader)).andReturn();
  }

  private void assertProblem(MvcResult result, int status, String code) throws Exception {
    assertThat(result.getResponse().getStatus())
        .as("problem response: %s", result.getResponse().getContentAsString())
        .isEqualTo(status);
    assertThat(result.getResponse().getContentType()).contains("application/problem+json");
    assertThat(problemCode(result)).isEqualTo(code);
  }

  private String codeOf(MvcResult result) throws Exception {
    return problemCode(result);
  }

  @Test
  void seriesAndNichesPersistWithValidationAndWorkspaceIsolation() throws Exception {
    Auth auth = loginAdmin();
    MvcResult nicheResult =
        postAs(auth, "/api/v1/niches", Map.of("name", "AI & Consumer Tech", "description", "Tech"));
    assertThat(nicheResult.getResponse().getStatus()).isEqualTo(201);
    String nicheId = body(nicheResult).get("id").asText();
    MvcResult duplicateNiche = postAs(auth, "/api/v1/niches", Map.of("name", "ai & consumer tech"));
    assertThat(duplicateNiche.getResponse().getStatus()).isEqualTo(409);
    assertThat(codeOf(duplicateNiche)).isEqualTo("NICHE_NAME_EXISTS");

    String name = "Tech in 60 Seconds " + UUID.randomUUID();
    MvcResult created = postAs(auth, "/api/v1/series", seriesPayload(name));
    assertThat(created.getResponse().getStatus()).isEqualTo(201);
    JsonNode series = body(created);
    String seriesId = series.get("id").asText();
    assertThat(series.get("workspaceId").asText()).isEqualTo(workspaceId.toString());
    assertThat(series.get("projectId").asText()).isEqualTo(projectId.toString());
    assertThat(series.get("nicheId").asText()).isEqualTo(nicheId);
    assertThat(series.get("nicheName").asText()).isEqualTo("AI & Consumer Tech");
    assertThat(series.get("language").asText()).isEqualTo("English");
    assertThat(series.get("tone").asText()).isEqualTo("Conversational");
    assertThat(series.get("audience").asText()).isEqualTo("Tech-curious professionals");
    assertThat(series.get("targetDurationSeconds").asInt()).isEqualTo(60);
    assertThat(series.get("aspectRatio").asText()).isEqualTo("9:16");
    assertThat(series.get("visualStyle").asText()).isEqualTo("Cinematic");
    assertThat(series.get("automationEnabled").asBoolean()).isFalse();
    assertThat(series.get("approvalMode").asText()).isEqualTo("REVIEW_BEFORE_PUBLISH");
    assertThat(series.get("schedule").get("daysOfWeek").toString()).isEqualTo("[1,3,5]");
    assertThat(series.get("schedule").get("timeOfDay").asText()).isEqualTo("09:00");
    assertThat(series.get("budget").get("monthlyLimit").asInt()).isEqualTo(100);

    MvcResult duplicate = postAs(auth, "/api/v1/series", seriesPayload(name.toUpperCase()));
    assertProblem(duplicate, 409, "SERIES_NAME_EXISTS");
    assertThat(codeOf(duplicate)).isEqualTo("SERIES_NAME_EXISTS");

    Map<String, Object> bad = seriesPayload("Bad Duration");
    bad.put("targetDurationSeconds", 5);
    assertThat(postAs(auth, "/api/v1/series", bad).getResponse().getStatus()).isEqualTo(400);
    assertThat(codeOf(postAs(auth, "/api/v1/series", bad))).isEqualTo("VALIDATION_FAILED");

    Workspace other =
        workspaceService.create(
            adminUserId, "Other " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD");
    Map<String, Object> foreignProject = seriesPayload("Foreign Project");
    foreignProject.put(
        "projectId", workspaceService.listProjects(other.id(), adminUserId).get(0).id().toString());
    MvcResult mismatch = postAs(auth, "/api/v1/series", foreignProject);
    assertThat(mismatch.getResponse().getStatus()).isEqualTo(400);
    assertThat(codeOf(mismatch)).isEqualTo("PROJECT_WORKSPACE_MISMATCH");

    assertThat(body(getAs(auth, "/api/v1/series")).size()).isEqualTo(1);

    Map<String, Object> update = new LinkedHashMap<>();
    update.put("tone", "Punchy");
    update.put("targetDurationSeconds", 90);
    update.put("approvalMode", "FULLY_AUTOMATED");
    update.put("automationEnabled", true);
    update.put(
        "schedule", Map.of("frequency", "DAILY", "daysOfWeek", List.of(), "timeOfDay", "07:30"));
    MvcResult updated = putAs(auth, "/api/v1/series/" + seriesId, update);
    assertThat(updated.getResponse().getStatus()).isEqualTo(200);
    JsonNode updatedBody = body(updated);
    assertThat(updatedBody.get("tone").asText()).isEqualTo("Punchy");
    assertThat(updatedBody.get("targetDurationSeconds").asInt()).isEqualTo(90);
    assertThat(updatedBody.get("approvalMode").asText()).isEqualTo("FULLY_AUTOMATED");
    assertThat(updatedBody.get("automationEnabled").asBoolean()).isTrue();
    assertThat(updatedBody.get("schedule").get("frequency").asText()).isEqualTo("DAILY");
    assertThat(body(getAs(auth, "/api/v1/series/" + seriesId)).get("tone").asText())
        .isEqualTo("Punchy");

    MvcResult invalidUpdate =
        putAs(auth, "/api/v1/series/" + seriesId, Map.of("approvalMode", "NOPE"));
    assertThat(invalidUpdate.getResponse().getStatus()).isEqualTo(400);
    assertThat(codeOf(invalidUpdate)).isEqualTo("INVALID_SERIES");

    String otherWs = secondWorkspaceId().toString();
    assertThat(getAs(auth, "/api/v1/series/" + seriesId, otherWs).getResponse().getStatus())
        .isEqualTo(404);
    assertThat(body(getAs(auth, "/api/v1/series", otherWs)).size()).isZero();
    MvcResult foreignDelete =
        mockMvc
            .perform(authed(delete("/api/v1/series/" + seriesId), auth, true, otherWs))
            .andReturn();
    assertThat(foreignDelete.getResponse().getStatus()).isEqualTo(404);

    assertThat(deleteAs(auth, "/api/v1/series/" + seriesId).getResponse().getStatus())
        .isEqualTo(204);
    assertThat(getAs(auth, "/api/v1/series/" + seriesId).getResponse().getStatus()).isEqualTo(404);
    JsonNode niches = body(getAs(auth, "/api/v1/niches"));
    assertThat(niches.size()).isEqualTo(1);
    assertThat(niches.get(0).get("id").asText()).isEqualTo(nicheId);
  }

  private JsonNode findTopic(JsonNode topics, String title) {
    for (int index = 0; index < topics.size(); index++) {
      if (title.equals(topics.get(index).get("title").asText())) {
        return topics.get(index);
      }
    }
    throw new AssertionError("Topic not found: " + title);
  }

  @Test
  void topicGenerationDeduplicatesReplaysAndSelects() throws Exception {
    Auth auth = loginAdmin();
    stubChat(TOPIC_MARKER, TOPICS_OUTPUT);
    String seriesId = createSeries(auth, "Topics " + UUID.randomUUID()).get("id").asText();

    JsonNode job = generateTopics(auth, UUID.fromString(seriesId), 3, "topics-key-1");
    assertThat(job.get("jobType").asText()).isEqualTo("TOPIC_GENERATION");
    assertThat(job.get("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(job.get("progress").asInt()).isEqualTo(100);
    assertThat(job.get("entityId").asText()).isEqualTo(seriesId);
    assertThat(job.get("message").asText()).isEqualTo("3 topics generated");
    assertThat(job.get("attempts").asInt()).isEqualTo(1);
    assertThat(job.get("error").isNull()).isTrue();
    assertThat(chatCalls()).isEqualTo(1);
    wireMock.verify(
        postRequestedFor(urlPathEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(TOPIC_MARKER)));

    JsonNode topics = body(getAs(auth, "/api/v1/topics?seriesId=" + seriesId));
    assertThat(topics.size()).isEqualTo(3);
    List<String> titles = new ArrayList<>();
    for (JsonNode topic : topics) {
      titles.add(topic.get("title").asText());
      assertThat(topic.get("status").asText()).isEqualTo("IDEA");
      assertThat(topic.get("seriesId").asText()).isEqualTo(seriesId);
      assertThat(topic.get("workspaceId").asText()).isEqualTo(workspaceId.toString());
    }
    assertThat(titles).containsExactlyInAnyOrder("Topic alpha", "Topic beta", "Topic gamma");
    JsonNode alpha = findTopic(topics, "Topic alpha");
    assertThat(alpha.get("score").asInt()).isEqualTo(88);
    assertThat(alpha.get("angle").asText()).isEqualTo("Data story");

    JsonNode replay = generateTopics(auth, UUID.fromString(seriesId), 3, "topics-key-1");
    assertThat(replay.get("id").asText()).isEqualTo(job.get("id").asText());
    assertThat(replay.get("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(chatCalls()).isEqualTo(1);

    JsonNode duplicateJob = generateTopics(auth, UUID.fromString(seriesId), 3, "topics-key-2");
    assertThat(duplicateJob.get("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(duplicateJob.get("message").asText()).isEqualTo("1 topic generated");
    assertThat(chatCalls()).isEqualTo(2);
    JsonNode allTopics = body(getAs(auth, "/api/v1/topics?seriesId=" + seriesId));
    assertThat(allTopics.size()).isEqualTo(4);
    assertThat(findTopic(allTopics, "Topic delta").get("score").asInt()).isEqualTo(65);
    assertThat(findTopic(allTopics, "Topic alpha").get("status").asText()).isEqualTo("IDEA");

    String alphaId = alpha.get("id").asText();
    String betaId = findTopic(topics, "Topic beta").get("id").asText();
    MvcResult selectBeta = postAs(auth, "/api/v1/topics/" + betaId + "/select", Map.of());
    assertThat(selectBeta.getResponse().getStatus()).isEqualTo(200);
    assertThat(body(selectBeta).get("status").asText()).isEqualTo("SELECTED");
    MvcResult selectAlpha = postAs(auth, "/api/v1/topics/" + alphaId + "/select", Map.of());
    assertThat(body(selectAlpha).get("status").asText()).isEqualTo("SELECTED");
    JsonNode afterSelect = body(getAs(auth, "/api/v1/topics?seriesId=" + seriesId));
    assertThat(findTopic(afterSelect, "Topic alpha").get("status").asText()).isEqualTo("SELECTED");
    assertThat(findTopic(afterSelect, "Topic beta").get("status").asText()).isEqualTo("IDEA");

    String otherWs = secondWorkspaceId().toString();
    assertThat(
            getAs(auth, "/api/v1/topics?seriesId=" + seriesId, otherWs).getResponse().getStatus())
        .isEqualTo(404);
    MvcResult foreignSelect =
        mockMvc
            .perform(
                authed(post("/api/v1/topics/" + alphaId + "/select"), auth, true, otherWs)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"))
            .andReturn();
    assertThat(foreignSelect.getResponse().getStatus()).isEqualTo(404);
    assertThat(codeOf(foreignSelect)).isEqualTo("TOPIC_NOT_FOUND");
  }

  private JsonNode findFailedJob(Auth auth, String errorCode) throws Exception {
    JsonNode page = body(getAs(auth, "/api/v1/jobs?status=FAILED&type=TOPIC_GENERATION"));
    JsonNode items = page.get("items");
    for (int index = 0; index < items.size(); index++) {
      JsonNode job = items.get(index);
      JsonNode error = job.get("error");
      if (error != null && !error.isNull() && errorCode.equals(error.asText())) {
        return job;
      }
    }
    throw new AssertionError("Failed job not found for error " + errorCode);
  }

  @Test
  void topicGenerationEnforcesBudgetAndRetriesFailedJobsByIdempotencyKey() throws Exception {
    Auth auth = loginAdmin();
    stubChat(TOPIC_MARKER, TOPICS_OUTPUT);
    String seriesId = createSeries(auth, "Guarded " + UUID.randomUUID()).get("id").asText();

    jdbc.sql(
            "INSERT INTO budget_limits (id, workspace_id, scope, target_id, period, amount,"
                + " currency) VALUES (?, ?, 'SERIES', ?, 'MONTHLY', 0, 'USD')")
        .params(UUID.randomUUID(), workspaceId, UUID.fromString(seriesId))
        .update();
    MvcResult blocked =
        postAs(
            auth,
            "/api/v1/topics/generate",
            Map.of("seriesId", seriesId, "count", 1, "idempotencyKey", "budget-key"));
    assertThat(blocked.getResponse().getStatus()).isEqualTo(202);
    JsonNode budgetJob = awaitJob(auth, body(blocked));
    assertThat(budgetJob.get("status").asText()).isEqualTo("FAILED");
    assertThat(budgetJob.get("error").asText()).isEqualTo("BUDGET_EXHAUSTED");
    assertThat(chatCalls()).isZero();
    assertThat(budgetJob.get("attempts").asInt()).isEqualTo(1);
    assertThat(budgetJob.get("progress").asInt()).isLessThan(100);
    jdbc.sql(
            "DELETE FROM budget_limits WHERE workspace_id = ? AND scope = 'SERIES' AND target_id = ?")
        .params(workspaceId, UUID.fromString(seriesId))
        .update();

    StubMapping failure = stubChatFailure(TOPIC_MARKER);
    MvcResult outage =
        postAs(
            auth,
            "/api/v1/topics/generate",
            Map.of("seriesId", seriesId, "count", 1, "idempotencyKey", "retry-key"));
    assertThat(outage.getResponse().getStatus()).isEqualTo(202);
    JsonNode failedJob = awaitJob(auth, body(outage));
    assertThat(failedJob.get("status").asText()).isEqualTo("FAILED");
    assertThat(chatCalls()).isEqualTo(1);
    assertThat(failedJob.get("attempts").asInt()).isEqualTo(1);
    assertThat(failedJob.get("error").asText()).isEqualTo("PROVIDER_UNAVAILABLE");

    wireMock.removeStub(failure);
    JsonNode retried = generateTopics(auth, UUID.fromString(seriesId), 1, "retry-key");
    assertThat(retried.get("id").asText()).isEqualTo(failedJob.get("id").asText());
    assertThat(retried.get("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(retried.get("attempts").asInt()).isEqualTo(2);
    assertThat(retried.get("message").asText()).isEqualTo("1 topic generated");
    assertThat(retried.get("error").isNull()).isTrue();
    assertThat(chatCalls()).isEqualTo(2);
    JsonNode topics = body(getAs(auth, "/api/v1/topics?seriesId=" + seriesId));
    assertThat(topics.size()).isEqualTo(1);
    assertThat(topics.get(0).get("title").asText()).isEqualTo("Topic alpha");
  }

  @Test
  void scriptGenerationEditingVersionsAndApproval() throws Exception {
    Auth auth = loginAdmin();
    stubChat(TOPIC_MARKER, TOPICS_OUTPUT);
    stubChat(SCRIPT_MARKER, SCRIPT_OUTPUT);
    stubChat(REWRITE_MARKER, REWRITE_OUTPUT);
    String seriesId = createSeries(auth, "Scripts " + UUID.randomUUID()).get("id").asText();
    generateTopics(auth, UUID.fromString(seriesId), 1, "topic-key");
    JsonNode topic = body(getAs(auth, "/api/v1/topics?seriesId=" + seriesId)).get(0);
    String topicId = topic.get("id").asText();

    JsonNode job = generateScript(auth, topicId, "script-key-1");
    assertThat(job.get("jobType").asText()).isEqualTo("SCRIPT_GENERATION");
    assertThat(job.get("status").asText()).isEqualTo("SUCCEEDED");
    String scriptId = job.get("entityId").asText();
    int callsAfterGenerate = chatCalls();
    assertThat(callsAfterGenerate).isEqualTo(2);

    JsonNode script = body(getAs(auth, "/api/v1/scripts/" + scriptId));
    assertThat(script.get("seriesId").asText()).isEqualTo(seriesId);
    assertThat(script.get("topicId").asText()).isEqualTo(topicId);
    assertThat(script.get("title").asText()).isEqualTo(topic.get("title").asText());
    assertThat(script.get("version").asInt()).isEqualTo(1);
    assertThat(script.get("status").asText()).isEqualTo("DRAFT");
    assertThat(script.get("body").asText()).contains("[SCENE 1]");
    assertThat(script.get("wordCount").asInt()).isPositive();
    assertThat(script.get("estimatedDurationSeconds").asInt()).isPositive();
    assertThat(script.get("scenes").size()).isEqualTo(2);
    assertThat(script.get("scenes").get(0).get("index").asInt()).isEqualTo(1);
    assertThat(script.get("scenes").get(0).get("visualPrompt").asText()).contains("9:16");
    assertThat(script.get("versions").size()).isEqualTo(1);
    assertThat(script.get("versions").get(0).get("note").asText())
        .isEqualTo("Generated from topic");
    assertThat(
            body(getAs(auth, "/api/v1/topics?seriesId=" + seriesId)).get(0).get("status").asText())
        .isEqualTo("USED");

    JsonNode replay = generateScript(auth, topicId, "script-key-1");
    assertThat(replay.get("id").asText()).isEqualTo(job.get("id").asText());
    assertThat(chatCalls()).isEqualTo(callsAfterGenerate);
    assertThatThrownBy(() ->
            scriptService.requireApproved(adminUserId, workspaceId, UUID.fromString(scriptId)))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("SCRIPT_NOT_APPROVED");
    MvcResult exists =
        postAs(
            auth,
            "/api/v1/scripts/generate",
            Map.of("topicId", topicId, "idempotencyKey", "script-key-2"));
    assertProblem(exists, 409, "SCRIPT_ALREADY_EXISTS");
    assertThat(body(getAs(auth, "/api/v1/scripts?seriesId=" + seriesId)).size()).isEqualTo(1);

    String editedBody =
        "[HOOK]\nEdited hook line\n\n[SCENE 1]\nEdited scene narration with enough words.";
    MvcResult edited = putAs(auth, "/api/v1/scripts/" + scriptId, Map.of("body", editedBody));
    assertThat(edited.getResponse().getStatus()).isEqualTo(200);
    JsonNode editedScript = body(edited);
    assertThat(editedScript.get("body").asText()).isEqualTo(editedBody);
    assertThat(editedScript.get("version").asInt()).isEqualTo(1);
    assertThat(editedScript.get("status").asText()).isEqualTo("DRAFT");
    assertThat(editedScript.get("scenes").size()).isEqualTo(1);
    assertThat(editedScript.get("wordCount").asInt())
        .isEqualTo(editedBody.strip().split("\\s+").length);
    assertThat(
            putAs(auth, "/api/v1/scripts/" + scriptId, Map.of("body", " "))
                .getResponse()
                .getStatus())
        .isEqualTo(400);

    MvcResult versionResult =
        postAs(
            auth, "/api/v1/scripts/" + scriptId + "/versions", Map.of("note", "Tightened scene"));
    assertThat(versionResult.getResponse().getStatus()).isEqualTo(201);
    JsonNode version = body(versionResult);
    assertThat(version.get("version").asInt()).isEqualTo(2);
    assertThat(version.get("note").asText()).isEqualTo("Tightened scene");
    assertThat(version.get("body").asText()).isEqualTo(editedBody);
    assertThat(body(getAs(auth, "/api/v1/scripts/" + scriptId + "/versions")).size()).isEqualTo(2);
    assertThat(body(getAs(auth, "/api/v1/scripts/" + scriptId)).get("version").asInt())
        .isEqualTo(2);

    MvcResult rewritten = postAs(auth, "/api/v1/scripts/" + scriptId + "/rewrite", Map.of());
    assertThat(rewritten.getResponse().getStatus()).isEqualTo(200);
    JsonNode rewrittenScript = body(rewritten);
    assertThat(rewrittenScript.get("version").asInt()).isEqualTo(3);
    assertThat(rewrittenScript.get("body").asText())
        .contains("Nobody talks about the hidden line item.");
    assertThat(rewrittenScript.get("versions").size()).isEqualTo(3);
    assertThat(rewrittenScript.get("versions").get(2).get("note").asText()).isEqualTo("AI rewrite");
    assertThat(rewrittenScript.get("status").asText()).isEqualTo("DRAFT");

    approveRejectLifecycle(auth, scriptId);
  }

  private void approveRejectLifecycle(Auth auth, String scriptId) throws Exception {
    JsonNode approved = body(postAs(auth, "/api/v1/scripts/" + scriptId + "/approve", Map.of()));
    assertThat(approved.get("status").asText()).isEqualTo("APPROVED");
    MvcResult editApproved =
        putAs(auth, "/api/v1/scripts/" + scriptId, Map.of("body", "Changed after approval"));
    assertProblem(editApproved, 409, "SCRIPT_APPROVED");
    MvcResult rewriteApproved = postAs(auth, "/api/v1/scripts/" + scriptId + "/rewrite", Map.of());
    assertProblem(rewriteApproved, 409, "SCRIPT_APPROVED");
    MvcResult approveAgain = postAs(auth, "/api/v1/scripts/" + scriptId + "/approve", Map.of());
    assertProblem(approveAgain, 409, "SCRIPT_ALREADY_APPROVED");
    assertThat(body(getAs(auth, "/api/v1/scripts/" + scriptId)).get("status").asText())
        .isEqualTo("APPROVED");

    JsonNode rejected = body(postAs(auth, "/api/v1/scripts/" + scriptId + "/reject", Map.of()));
    assertThat(rejected.get("status").asText()).isEqualTo("REJECTED");
    JsonNode reEdited =
        body(
            putAs(
                auth,
                "/api/v1/scripts/" + scriptId,
                Map.of("body", "A fresh draft after rejection.")));
    assertThat(reEdited.get("status").asText()).isEqualTo("DRAFT");
    JsonNode reApproved = body(postAs(auth, "/api/v1/scripts/" + scriptId + "/approve", Map.of()));
    assertThat(reApproved.get("status").asText()).isEqualTo("APPROVED");
    assertThat(
            scriptService
                .requireApproved(adminUserId, workspaceId, UUID.fromString(scriptId))
                .script()
                .status()
                .name())
        .isEqualTo("APPROVED");
  }

  @Test
  void scriptHookPlatformMetadataAndWorkspaceIsolation() throws Exception {
    Auth auth = loginAdmin();
    stubChat(TOPIC_MARKER, TOPICS_OUTPUT);
    stubChat(SCRIPT_MARKER, SCRIPT_OUTPUT);
    stubChat(HOOK_MARKER, "\"A hook nobody expects.\"");
    stubChat(METADATA_MARKER, METADATA_OUTPUT);
    String seriesId = createSeries(auth, "Metadata " + UUID.randomUUID()).get("id").asText();
    generateTopics(auth, UUID.fromString(seriesId), 1, "topic-key");
    String topicId =
        body(getAs(auth, "/api/v1/topics?seriesId=" + seriesId)).get(0).get("id").asText();
    String scriptId = generateScript(auth, topicId, "script-key").get("entityId").asText();

    MvcResult hook = postAs(auth, "/api/v1/scripts/" + scriptId + "/hook", Map.of());
    assertThat(hook.getResponse().getStatus()).isEqualTo(200);
    assertThat(body(hook).get("hook").asText()).isEqualTo("A hook nobody expects.");

    MvcResult metadata = postAs(auth, "/api/v1/scripts/" + scriptId + "/metadata", Map.of());
    assertThat(metadata.getResponse().getStatus()).isEqualTo(200);
    JsonNode md = body(metadata);
    assertThat(md.get("scriptId").asText()).isEqualTo(scriptId);
    assertThat(md.get("youtube").get("title").asText()).isEqualTo("The hidden cost of cheap gear");
    assertThat(md.get("youtube").get("tags").toString()).isEqualTo("[\"tech\",\"buying guide\"]");
    assertThat(md.get("facebook").get("description").asText())
        .isEqualTo("Facebook cut of the script.");
    assertThat(md.get("instagram").get("caption").asText())
        .isEqualTo("Cheap gear? Watch this first.");
    assertThat(md.get("instagram").get("hashtags").toString())
        .isEqualTo("[\"#tech\",\"#shopping\"]");

    String persistedTitle =
        jdbc.sql("SELECT platform_metadata->'youtube'->>'title' FROM scripts WHERE id = ?")
            .param(UUID.fromString(scriptId))
            .query(String.class)
            .single();
    assertThat(persistedTitle).isEqualTo("The hidden cost of cheap gear");
    assertThat(
            jdbc.sql("SELECT count(*) FROM script_versions WHERE script_id = ?")
                .param(UUID.fromString(scriptId))
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM audit_logs WHERE workspace_id = ?"
                        + " AND action = 'SCRIPT_METADATA_GENERATED'")
                .param(workspaceId)
                .query(Long.class)
                .single())
        .isEqualTo(1);

    String otherWs = secondWorkspaceId().toString();
    assertThat(getAs(auth, "/api/v1/scripts/" + scriptId, otherWs).getResponse().getStatus())
        .isEqualTo(404);
    MvcResult foreignApprove =
        mockMvc
            .perform(
                authed(post("/api/v1/scripts/" + scriptId + "/approve"), auth, true, otherWs)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"))
            .andReturn();
    assertThat(foreignApprove.getResponse().getStatus()).isEqualTo(404);
  }

  @Test
  void promptTemplatesVersionAndJobsReportProgress() throws Exception {
    Auth auth = loginAdmin();
    JsonNode templates = body(getAs(auth, "/api/v1/prompt-templates"));
    assertThat(templates.size()).isEqualTo(5);
    List<String> keys = new ArrayList<>();
    for (JsonNode template : templates) {
      keys.add(template.get("templateKey").asText());
      assertThat(template.get("activeVersion").asInt()).isEqualTo(1);
      assertThat(template.get("content").asText()).isNotBlank();
      assertThat(template.get("versions").size()).isEqualTo(1);
    }
    assertThat(keys)
        .containsExactlyInAnyOrder(
            "topic_ideas",
            "script_generation",
            "script_rewrite",
            "script_hook",
            "platform_metadata");

    MvcResult created =
        postAs(
            auth,
            "/api/v1/prompt-templates",
            Map.of(
                "templateKey", "custom_outline",
                "kind", "SCRIPT",
                "content", "Outline for {{seriesName}} v1"));
    assertThat(created.getResponse().getStatus()).isEqualTo(201);
    JsonNode first = body(created);
    assertThat(first.get("activeVersion").asInt()).isEqualTo(1);
    assertThat(first.get("versions").size()).isEqualTo(1);

    MvcResult second =
        postAs(
            auth,
            "/api/v1/prompt-templates",
            Map.of(
                "templateKey", "custom_outline",
                "kind", "SCRIPT",
                "content", "Outline for {{seriesName}} v2"));
    assertThat(second.getResponse().getStatus()).isEqualTo(201);
    JsonNode secondBody = body(second);
    assertThat(secondBody.get("activeVersion").asInt()).isEqualTo(2);
    assertThat(secondBody.get("content").asText()).isEqualTo("Outline for {{seriesName}} v2");
    assertThat(secondBody.get("versions").size()).isEqualTo(2);
    assertThat(secondBody.get("versions").get(0).get("content").asText())
        .isEqualTo("Outline for {{seriesName}} v1");
    assertThat(secondBody.get("versions").get(1).get("version").asInt()).isEqualTo(2);

    MvcResult kindMismatch =
        postAs(
            auth,
            "/api/v1/prompt-templates",
            Map.of("templateKey", "custom_outline", "kind", "HOOK", "content", "Different kind"));
    assertProblem(kindMismatch, 400, "PROMPT_KIND_MISMATCH");
    MvcResult badKind =
        postAs(
            auth,
            "/api/v1/prompt-templates",
            Map.of("templateKey", "bad_kind", "kind", "NOPE", "content", "x"));
    assertProblem(badKind, 400, "INVALID_PROMPT_TEMPLATE");
    MvcResult badKey =
        postAs(
            auth,
            "/api/v1/prompt-templates",
            Map.of("templateKey", "Bad Key!", "kind", "SCRIPT", "content", "x"));
    assertThat(badKey.getResponse().getStatus()).isEqualTo(400);

    String otherWs = secondWorkspaceId().toString();
    JsonNode otherTemplates = body(getAs(auth, "/api/v1/prompt-templates", otherWs));
    assertThat(otherTemplates.size()).isEqualTo(5);
    assertThat(otherTemplates.toString()).doesNotContain("custom_outline");

    stubChat(TOPIC_MARKER, TOPICS_OUTPUT);
    String seriesId = createSeries(auth, "Jobs " + UUID.randomUUID()).get("id").asText();
    JsonNode job = generateTopics(auth, UUID.fromString(seriesId), 2, "jobs-key");
    String jobId = job.get("id").asText();
    MvcResult jobGet = getAs(auth, "/api/v1/jobs/" + jobId);
    assertThat(jobGet.getResponse().getStatus()).isEqualTo(200);
    assertThat(body(jobGet).get("id").asText()).isEqualTo(jobId);
    assertThat(body(jobGet).get("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(body(jobGet).get("jobType").asText()).isEqualTo("TOPIC_GENERATION");
    assertThat(body(jobGet).get("queue").asText()).isEqualTo("yippilo.topic.jobs");
    assertThat(body(jobGet).get("message").asText()).isEqualTo("2 topics generated");

    JsonNode page =
        body(getAs(auth, "/api/v1/jobs?status=SUCCEEDED&type=TOPIC_GENERATION&page=0&size=10"));
    assertThat(page.get("totalElements").asLong()).isEqualTo(1);
    assertThat(page.get("items").get(0).get("id").asText()).isEqualTo(jobId);
    assertThat(page.get("page").asInt()).isZero();
    assertThat(page.get("size").asInt()).isEqualTo(10);

    assertProblem(getAs(auth, "/api/v1/jobs?status=NOPE"), 400, "INVALID_JOB_STATUS");
    assertProblem(getAs(auth, "/api/v1/jobs/" + UUID.randomUUID()), 404, "JOB_NOT_FOUND");
    assertProblem(getAs(auth, "/api/v1/jobs/" + jobId, otherWs), 404, "JOB_NOT_FOUND");

    MvcResult unauthenticated = mockMvc.perform(get("/api/v1/series")).andReturn();
    assertThat(unauthenticated.getResponse().getStatus()).isEqualTo(401);
    assertThat(unauthenticated.getResponse().getContentType()).contains("application/problem+json");
  }
}
