package com.yippilo.studio.boot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.yippilo.studio.application.automation.AutomationSchedulerService;
import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.provider.ModelRoutingService;
import com.yippilo.studio.application.provider.ModelRoutingService.TaskMappingCommand;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.ProviderHubService.AddCredentialCommand;
import com.yippilo.studio.application.provider.ProviderHubService.RegisterProviderCommand;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.provider.port.UsageRepository;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.CostType;
import com.yippilo.studio.domain.provider.GenerationUsage;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.provider.TaskType;
import com.yippilo.studio.domain.provider.UsageSource;
import com.yippilo.studio.domain.provider.UsageStatus;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 8 gate: per-series automation configuration, timezone-aware due-scan claims, approval
 * gates, budget admission, restart recovery and persisted notifications against real PostgreSQL and
 * a WireMock OpenAI-compatible stub (no paid provider is called, no FFmpeg render is needed).
 */
@Tag("integration")
@Tag("phase-8")
@AutoConfigureMockMvc
class AutomationIT extends AbstractIntegrationTest {

  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";
  private static final String RAW_API_KEY = "sk-live-automation-secret-1234567";
  private static final String MODELS_JSON =
      "{\"object\":\"list\",\"data\":[{\"id\":\"gpt-4o-mini\"}]}";
  private static final String PRICING_JSON =
      "{\"inputPer1k\":1.0,\"outputPer1k\":2.0,\"currency\":\"USD\"}";
  private static final String TOPIC_MARKER = "TITLE | ANGLE | SCORE";
  private static final String SCRIPT_MARKER = "Begin the response with [HOOK]";

  private static WireMockServer wireMock;

  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private ProviderHubService hubService;
  @Autowired private ModelRoutingService routingService;
  @Autowired private ProviderRepository providerRepository;
  @Autowired private AutomationSchedulerService schedulerService;
  @Autowired private AutomationConfigRepository configRepository;
  @Autowired private AutomationRunRepository runRepository;
  @Autowired private UsageRepository usageRepository;

  private UUID adminUserId;
  private UUID workspaceId;
  private UUID projectId;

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
            adminUserId,
            "Automation Studio " + UUID.randomUUID(),
            WorkspaceType.LOCAL,
            "UTC",
            "USD");
    workspaceId = workspace.id();
    projectId = workspaceService.listProjects(workspaceId, adminUserId).get(0).id();
    configureStubProvider();
  }

  /** Registers an enabled OpenAI-compatible stub provider routed for topic + script generation. */
  private void configureStubProvider() {
    wireMock.stubFor(
        WireMock.get(urlPathEqualTo("/v1/models"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(MODELS_JSON)));
    stubChat(
        TOPIC_MARKER,
        "Here are your ideas:\nAutomation topic alpha | Data story | 91\n"
            + "Automation topic beta | Contrarian | 70\n");
    stubChat(
        SCRIPT_MARKER,
        "[HOOK]\nAutomation hook line.\n\n[SCENE 1]\nFirst automation scene narration.\n\n"
            + "[CTA]\nFollow for the next brief.\n");
    String base = "http://127.0.0.1:" + wireMock.port() + "/v1";
    UUID providerId =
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
                            "Automation stub",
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
                    "automation-key-" + UUID.randomUUID(),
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

  private void stubChat(String marker, String output) {
    String content;
    try {
      Map<String, Object> response = new LinkedHashMap<>();
      response.put("id", "chatcmpl-automation");
      response.put(
          "choices",
          List.of(Map.of("index", 0, "message", Map.of("role", "assistant", "content", output))));
      response.put("usage", Map.of("prompt_tokens", 20, "completion_tokens", 12));
      content = json.writeValueAsString(response);
    } catch (RuntimeException exception) {
      throw new IllegalStateException(exception);
    }
    wireMock.stubFor(
        WireMock.post(urlPathEqualTo("/v1/chat/completions"))
            .withRequestBody(containing(marker))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(content)));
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

  private JsonNode createSeries(Auth auth, String name) throws Exception {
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
    payload.put("narrationVoice", "Serena");
    payload.put("approvalMode", "REVIEW_BEFORE_PUBLISH");
    payload.put(
        "schedule",
        Map.of("frequency", "WEEKLY", "daysOfWeek", List.of(1, 3, 5), "timeOfDay", "09:00"));
    payload.put("budget", Map.of("dailyLimit", 5, "monthlyLimit", 100, "currency", "USD"));
    MvcResult result =
        mockMvc
            .perform(
                authed(post("/api/v1/series"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(payload)))
            .andExpect(status().isCreated())
            .andReturn();
    return body(result);
  }

  private Map<String, Object> configPayload(UUID seriesId, Map<String, Object> overrides) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("seriesId", seriesId.toString());
    payload.put("enabled", true);
    payload.put("frequency", "DAILY");
    payload.put("timeOfDay", "09:00");
    payload.put("timezone", "UTC");
    payload.put("destinations", List.of("YOUTUBE"));
    payload.put("autoPublish", true);
    payload.put("scriptApproval", "MANUAL");
    payload.put("videoApproval", "MANUAL");
    payload.put("publishingApproval", "MANUAL");
    payload.put("budget", Map.of());
    if (overrides != null) {
      payload.putAll(overrides);
    }
    return payload;
  }

  private JsonNode createConfig(Auth auth, UUID seriesId, Map<String, Object> overrides)
      throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                authed(post("/api/v1/automation/configurations"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(configPayload(seriesId, overrides))))
            .andExpect(status().isCreated())
            .andReturn();
    return body(result);
  }

  private void makeDue(UUID configId, Instant due) {
    jdbc.sql("UPDATE automation_configs SET next_run_at = ?::timestamptz WHERE id = ?")
        .params(OffsetDateTime.ofInstant(due, ZoneOffset.UTC), configId)
        .update();
  }

  @Test
  void configurationLifecycleValidatesUniquenessPausesAndIsolatesWorkspaces() throws Exception {
    Auth auth = loginAdmin();
    String seriesName = "Automation Series " + UUID.randomUUID();
    UUID seriesId = UUID.fromString(createSeries(auth, seriesName).get("id").asText());

    JsonNode created = createConfig(auth, seriesId, null);
    UUID configId = UUID.fromString(created.get("id").asText());
    assertThat(created.get("frequency").asText()).isEqualTo("DAILY");
    assertThat(created.get("nextRunAt").isNull()).isFalse();
    assertThat(created.get("paused").asBoolean()).isFalse();
    assertThat(Instant.parse(created.get("nextRunAt").asText())).isAfter(Instant.now());

    MvcResult duplicate =
        mockMvc
            .perform(
                authed(post("/api/v1/automation/configurations"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(configPayload(seriesId, null))))
            .andReturn();
    assertThat(duplicate.getResponse().getStatus()).isEqualTo(409);
    assertThat(problemCode(duplicate)).isEqualTo("AUTOMATION_EXISTS_FOR_SERIES");

    UUID otherSeries =
        UUID.fromString(createSeries(auth, "Invalid " + UUID.randomUUID()).get("id").asText());
    MvcResult invalidZone =
        mockMvc
            .perform(
                authed(post("/api/v1/automation/configurations"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            configPayload(otherSeries, Map.of("timezone", "Mars/Olympus")))))
            .andReturn();
    assertThat(invalidZone.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemCode(invalidZone)).isEqualTo("INVALID_AUTOMATION_CONFIG");

    Map<String, Object> weekly = new LinkedHashMap<>();
    weekly.put("frequency", "WEEKLY");
    weekly.put("daysOfWeek", List.of(2, 4));
    weekly.put("timeOfDay", "18:30");
    weekly.put("timezone", "Europe/Berlin");
    weekly.put("destinations", List.of("youtube", "instagram"));
    weekly.put("scriptApproval", "AUTOMATIC");
    weekly.put("videoApproval", "MANUAL");
    weekly.put("publishingApproval", "AUTOMATIC");
    MvcResult updated =
        mockMvc
            .perform(
                authed(put("/api/v1/automation/configurations/" + configId), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(configPayload(seriesId, weekly))))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode updatedBody = body(updated);
    assertThat(updatedBody.get("frequency").asText()).isEqualTo("WEEKLY");
    assertThat(updatedBody.get("timezone").asText()).isEqualTo("Europe/Berlin");
    assertThat(updatedBody.get("scriptApproval").asText()).isEqualTo("AUTOMATIC");
    assertThat(updatedBody.get("destinations").toString()).contains("YOUTUBE", "INSTAGRAM");

    MvcResult paused =
        mockMvc
            .perform(
                authed(post("/api/v1/automation/" + configId + "/pause"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"reason\":\"Budget review\"}"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(paused).get("paused").asBoolean()).isTrue();
    assertThat(body(paused).get("pauseReason").asText()).isEqualTo("Budget review");
    assertThat(configRepository.findById(configId).orElseThrow().isClaimable(Instant.now()))
        .isFalse();

    MvcResult resumed =
        mockMvc
            .perform(authed(post("/api/v1/automation/" + configId + "/resume"), auth, true))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(resumed).get("paused").asBoolean()).isFalse();
    assertThat(Instant.parse(body(resumed).get("nextRunAt").asText())).isAfter(Instant.now());

    UUID otherWorkspace =
        workspaceService
            .create(
                adminUserId,
                "Other Automation " + UUID.randomUUID(),
                WorkspaceType.LOCAL,
                "UTC",
                "USD")
            .id();
    mockMvc
        .perform(
            authed(
                get("/api/v1/automation/configurations/" + configId),
                auth,
                false,
                otherWorkspace.toString()))
        .andExpect(status().isNotFound());

    mockMvc
        .perform(authed(delete("/api/v1/automation/configurations/" + configId), auth, true))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(authed(get("/api/v1/automation/configurations/" + configId), auth, false))
        .andExpect(status().isNotFound());
  }

  @Test
  void dueScanClaimsEachSlotOnceAndStopsAtTheScriptApprovalGate() throws Exception {
    Auth auth = loginAdmin();
    UUID seriesId =
        UUID.fromString(createSeries(auth, "Gate Series " + UUID.randomUUID()).get("id").asText());
    JsonNode config = createConfig(auth, seriesId, null);
    UUID configId = UUID.fromString(config.get("id").asText());
    Instant slot = Instant.now().minusSeconds(120);
    makeDue(configId, slot);

    AutomationSchedulerService.TickResult first = schedulerService.tick();
    assertThat(first.claimed()).isGreaterThanOrEqualTo(1);

    List<AutomationRun> runs = runRepository.listByWorkspace(workspaceId, seriesId, 10);
    assertThat(runs).hasSize(1);
    AutomationRun run = runs.get(0);
    assertThat(run.trigger()).isEqualTo("SCHEDULE");
    assertThat(run.scheduledFor()).isEqualTo(slot);
    assertThat(run.outcome()).as("run note: %s", run.note()).isEqualTo(RunOutcome.SUCCEEDED);
    assertThat(run.stage()).isEqualTo(AutomationStage.SCRIPT_APPROVAL);
    assertThat(run.producedScriptId()).isNotNull();
    assertThat(run.note()).contains("Awaiting manual script approval");
    assertThat(run.finishedAt()).isNotNull();

    // The configuration advanced to the next slot, so a second tick claims nothing for this slot.
    AutomationSchedulerService.TickResult second = schedulerService.tick();
    assertThat(second.claimed()).isZero();
    assertThat(runRepository.listByWorkspace(workspaceId, seriesId, 10)).hasSize(1);
    assertThat(configRepository.findById(configId).orElseThrow().nextRunAt())
        .isAfter(Instant.now());

    // A duplicate insert for the same (configuration, slot) is rejected by the store.
    AutomationRun duplicate =
        new AutomationRun(
            UUID.randomUUID(),
            workspaceId,
            configId,
            seriesId,
            slot,
            Instant.now(),
            "SCHEDULE",
            RunOutcome.RUNNING,
            AutomationStage.TOPIC_GENERATION,
            null,
            null,
            null,
            null);
    assertThat(runRepository.insertIfAbsent(duplicate)).isEmpty();

    // Paused automation is never claimed even when its slot is in the past.
    mockMvc
        .perform(authed(post("/api/v1/automation/" + configId + "/pause"), auth, true))
        .andExpect(status().isOk());
    makeDue(configId, Instant.now().minusSeconds(60));
    assertThat(schedulerService.tick().claimed()).isZero();

    // Manual trigger is refused while paused (409) and does not bypass the lifecycle.
    MvcResult runNow =
        mockMvc
            .perform(authed(post("/api/v1/automation/" + configId + "/run"), auth, true))
            .andReturn();
    assertThat(runNow.getResponse().getStatus()).isEqualTo(409);
    assertThat(problemCode(runNow)).isEqualTo("AUTOMATION_PAUSED");
  }

  @Test
  void budgetExhaustionPausesTheAutomationAndRaisesAReadableNotification() throws Exception {
    Auth auth = loginAdmin();
    UUID seriesId =
        UUID.fromString(
            createSeries(auth, "Budget Series " + UUID.randomUUID()).get("id").asText());
    JsonNode config = createConfig(auth, seriesId, Map.of("budget", Map.of("monthlyLimit", 0.01)));
    UUID configId = UUID.fromString(config.get("id").asText());

    usageRepository.insert(
        new GenerationUsage(
            UUID.randomUUID(),
            workspaceId,
            null,
            UUID.randomUUID(),
            null,
            TaskType.TOPIC_IDEATION,
            BillingMode.BYOK,
            UsageStatus.SUCCEEDED,
            null,
            120,
            60,
            null,
            null,
            new BigDecimal("0.050000"),
            new BigDecimal("0.050000"),
            CostType.ACTUAL,
            UsageSource.PROVIDER_REPORTED,
            "USD",
            "budget-" + UUID.randomUUID(),
            null,
            null,
            Instant.now()));

    makeDue(configId, Instant.now().minusSeconds(90));
    assertThat(schedulerService.tick().claimed()).isGreaterThanOrEqualTo(1);

    AutomationRun run = runRepository.listByWorkspace(workspaceId, seriesId, 5).get(0);
    assertThat(run.outcome()).isEqualTo(RunOutcome.FAILED);
    assertThat(run.stage()).isEqualTo(AutomationStage.TOPIC_GENERATION);
    assertThat(run.note()).contains("AUTOMATION_BUDGET_EXHAUSTED");

    // The automation is paused at the budget boundary instead of retrying every slot.
    assertThat(configRepository.findById(configId).orElseThrow().paused()).isTrue();
    assertThat(configRepository.findById(configId).orElseThrow().pauseReason())
        .contains("AUTOMATION_BUDGET_EXHAUSTED");

    // No paid call was attempted: the run was denied before topic generation.
    assertThat(wireMock.findAll(WireMock.postRequestedFor(urlPathEqualTo("/v1/chat/completions"))))
        .isEmpty();

    MvcResult unread =
        mockMvc
            .perform(authed(get("/api/v1/notifications?unreadOnly=true"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    String listed = unread.getResponse().getContentAsString();
    assertThat(listed).contains("Automation paused").contains("WARNING").contains("budget");

    mockMvc
        .perform(authed(post("/api/v1/notifications/read-all"), auth, true))
        .andExpect(status().isNoContent());
    MvcResult afterRead =
        mockMvc
            .perform(authed(get("/api/v1/notifications?unreadOnly=true"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(afterRead.getResponse().getContentAsString()).doesNotContain("Automation paused");
  }

  @Test
  void restartRecoveryFailsAbandonedRunsAndRunHistoryIsQueryable() throws Exception {
    Auth auth = loginAdmin();
    UUID seriesId =
        UUID.fromString(
            createSeries(auth, "Recovery Series " + UUID.randomUUID()).get("id").asText());
    JsonNode config = createConfig(auth, seriesId, null);
    UUID configId = UUID.fromString(config.get("id").asText());

    Instant startedAt = Instant.now().minus(Duration.ofHours(2));
    AutomationRun abandoned =
        new AutomationRun(
            UUID.randomUUID(),
            workspaceId,
            configId,
            seriesId,
            startedAt,
            startedAt,
            "SCHEDULE",
            RunOutcome.RUNNING,
            AutomationStage.MEDIA_GENERATION,
            null,
            null,
            null,
            null);
    assertThat(runRepository.insertIfAbsent(abandoned)).isPresent();

    assertThat(schedulerService.recoverStaleRuns(Duration.ofHours(1))).isGreaterThanOrEqualTo(1);

    AutomationRun recovered = runRepository.findById(abandoned.id()).orElseThrow();
    assertThat(recovered.outcome()).isEqualTo(RunOutcome.FAILED);
    assertThat(recovered.stage()).isEqualTo(AutomationStage.MEDIA_GENERATION);
    assertThat(recovered.note()).contains("AUTOMATION_RUN_ABANDONED");
    assertThat(recovered.finishedAt()).isNotNull();

    MvcResult runs =
        mockMvc
            .perform(authed(get("/api/v1/automation/runs?seriesId=" + seriesId), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode listed = body(runs);
    assertThat(listed.isArray()).isTrue();
    assertThat(listed.size()).isEqualTo(1);
    assertThat(listed.get(0).get("stage").asText()).isEqualTo("MEDIA_GENERATION");
    assertThat(listed.get(0).get("outcome").asText()).isEqualTo("FAILED");
  }
}
