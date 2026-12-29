package com.yippilo.studio.boot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.provider.ProviderAdmissionService;
import com.yippilo.studio.application.provider.ProviderAdmissionService.AdmissionRequest;
import com.yippilo.studio.application.provider.ProviderAdmissionService.AdmissionResult;
import com.yippilo.studio.application.provider.ProviderAdmissionService.SettlementCommand;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.ProviderHubService.AddCredentialCommand;
import com.yippilo.studio.application.provider.ProviderHubService.RegisterProviderCommand;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.CostType;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.provider.TaskType;
import com.yippilo.studio.domain.provider.UsageSource;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
 * Phase 9 gate: immutable billing ledger, reconciliation, usage export, dashboard/activity, runtime
 * settings, development reset and workspace export/deletion against real PostgreSQL, SeaweedFS and
 * a WireMock OpenAI-compatible stub.
 */
@Tag("integration")
@Tag("phase-9")
@AutoConfigureMockMvc
class BillingIT extends AbstractIntegrationTest {

  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";
  private static final String RAW_API_KEY = "sk-live-billing-secret-1234567890";
  private static final String MODELS_JSON =
      "{\"object\":\"list\",\"data\":[{\"id\":\"gpt-4o-mini\"}]}";
  private static final String PRICING_JSON =
      "{\"inputPer1k\":1.0,\"outputPer1k\":2.0,\"currency\":\"USD\"}";

  private static WireMockServer wireMock;

  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private ProviderHubService hubService;
  @Autowired private ProviderRepository providerRepository;
  @Autowired private ProviderAdmissionService admissionService;
  @Autowired private ObjectStoragePort objectStoragePort;

  private UUID adminUserId;
  private UUID workspaceId;
  private UUID providerId;
  private UUID credentialId;
  private UUID modelId;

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
            adminUserId, "Billing Studio " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD");
    workspaceId = workspace.id();
    configureStubProvider();
  }

  private void configureStubProvider() {
    wireMock.stubFor(
        WireMock.get(urlPathEqualTo("/v1/models"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(MODELS_JSON)));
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
                            "Billing stub",
                            "Test",
                            base,
                            "API_KEY",
                            List.of("TEXT", "IMAGE")))
                    .id());
    hubService.updateProvider(adminUserId, workspaceId, providerId, base, true);
    credentialId =
        hubService
            .addCredential(
                adminUserId,
                workspaceId,
                new AddCredentialCommand(
                    providerId,
                    "billing-key-" + UUID.randomUUID(),
                    BillingMode.BYOK,
                    RAW_API_KEY,
                    null))
            .credential()
            .id();
    hubService.validateCredential(adminUserId, workspaceId, credentialId);
    var discovery = hubService.discoverModels(adminUserId, workspaceId, providerId);
    modelId =
        discovery.models().stream()
            .filter(model -> "gpt-4o-mini".equals(model.externalModelId()))
            .findFirst()
            .orElseThrow()
            .id();
    jdbc.sql("UPDATE provider_models SET pricing_metadata = ?::jsonb WHERE id = ?")
        .params(PRICING_JSON, modelId)
        .update();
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
    builder
        .cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()))
        .header("X-Workspace-Id", workspaceId.toString());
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

  private AdmissionResult admit(String key, String estimate) {
    return admissionService.admit(
        new AdmissionRequest(
            workspaceId,
            credentialId,
            providerId,
            modelId,
            null,
            TaskType.TOPIC_IDEATION,
            BillingMode.BYOK,
            "USD",
            100,
            100,
            new BigDecimal(estimate),
            true,
            key));
  }

  @Test
  void ledgerRecordsReserveDebitReleaseAndReconciliationForPaidCalls() throws Exception {
    Auth auth = loginAdmin();
    String run = UUID.randomUUID().toString();
    AdmissionResult settled = admit("bill-" + run + "-a", "0.020000");
    admissionService.settle(
        new SettlementCommand(
            settled.reservationId(),
            120,
            60,
            null,
            null,
            new BigDecimal("0.010000"),
            new BigDecimal("0.010000"),
            CostType.ACTUAL,
            UsageSource.PROVIDER_REPORTED));
    AdmissionResult released = admit("bill-" + run + "-b", "0.020000");
    admissionService.release(released.reservationId(), "PROVIDER_TIMEOUT");

    MvcResult transactions =
        mockMvc
            .perform(authed(get("/api/v1/billing/transactions?ledger=BYOK&size=50"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode page = body(transactions);
    assertThat(page.get("totalElements").asLong()).isGreaterThanOrEqualTo(5);

    List<JsonNode> entries = new java.util.ArrayList<>();
    page.get("items").forEach(entries::add);
    var settledTypes =
        entries.stream()
            .filter(entry ->
                entry.get("referenceId").asText().equals(settled.reservationId().toString()))
            .map(entry ->
                entry.get("transactionType").asText()
                    + ":"
                    + entry.get("amount").decimalValue().stripTrailingZeros().toPlainString())
            .sorted()
            .toList();
    assertThat(settledTypes).containsExactly("DEBIT:0.01", "RELEASE:0.01", "RESERVE:0.02");
    var releasedTypes =
        entries.stream()
            .filter(entry ->
                entry.get("referenceId").asText().equals(released.reservationId().toString()))
            .map(entry ->
                entry.get("transactionType").asText()
                    + ":"
                    + entry.get("amount").decimalValue().stripTrailingZeros().toPlainString())
            .sorted()
            .toList();
    assertThat(releasedTypes).containsExactly("RELEASE:0.02", "RESERVE:0.02");

    JsonNode reconciliations =
        body(
            mockMvc
                .perform(authed(get("/api/v1/billing/reconciliation"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    List<JsonNode> reconciliationList = new java.util.ArrayList<>();
    reconciliations.forEach(reconciliationList::add);
    JsonNode reconciled =
        reconciliationList.stream()
            .filter(entry -> entry.get("outcome").asText().equals("RECONCILED"))
            .findFirst()
            .orElseThrow();
    assertThat(reconciled.get("estimatedAmount").decimalValue()).isEqualByComparingTo("0.02");
    assertThat(reconciled.get("actualAmount").decimalValue()).isEqualByComparingTo("0.01");
    assertThat(reconciled.get("releasedAmount").decimalValue()).isEqualByComparingTo("0.01");
    assertThat(reconciliationList)
        .anyMatch(entry ->
            entry.get("outcome").asText().equals("FAILED")
                && entry.get("releasedAmount").decimalValue().compareTo(new BigDecimal("0.02"))
                    == 0);

    JsonNode accounts =
        body(
            mockMvc
                .perform(authed(get("/api/v1/billing/accounts"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(accounts.size()).isEqualTo(1);
    assertThat(accounts.get(0).get("ledger").asText()).isEqualTo("BYOK");
    assertThat(accounts.get(0).get("balance").decimalValue()).isEqualByComparingTo("-0.01");

    JsonNode credits =
        body(
            mockMvc
                .perform(authed(get("/api/v1/billing/credits"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(credits.get("gatewayConfigured").asBoolean()).isFalse();
    assertThat(credits.get("managedCredits").size()).isZero();
  }

  @Test
  void usageExportAndDashboardReportPersistedWorkspaceData() throws Exception {
    Auth auth = loginAdmin();
    AdmissionResult admitted = admit("bill-usage-" + UUID.randomUUID(), "0.020000");
    admissionService.settle(
        new SettlementCommand(
            admitted.reservationId(),
            90,
            40,
            null,
            null,
            new BigDecimal("0.015000"),
            new BigDecimal("0.015000"),
            CostType.ACTUAL,
            UsageSource.PROVIDER_REPORTED));

    MvcResult csv =
        mockMvc
            .perform(authed(get("/api/v1/usage/export?format=csv"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(csv.getResponse().getContentType()).contains("text/csv");
    assertThat(csv.getResponse().getHeader("Content-Disposition")).contains("usage-");
    String csvBody = csv.getResponse().getContentAsString();
    assertThat(csvBody).startsWith("id,providerId,modelId,task");
    assertThat(csvBody).contains("ACTUAL").contains("TOPIC_IDEATION");

    MvcResult jsonExport =
        mockMvc
            .perform(authed(get("/api/v1/usage/export?format=json"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(jsonExport.getResponse().getContentType()).contains("application/json");
    JsonNode exported = json.readTree(jsonExport.getResponse().getContentAsString());
    assertThat(exported.isArray()).isTrue();
    assertThat(exported.size()).isGreaterThanOrEqualTo(1);

    MvcResult badFormat =
        mockMvc.perform(authed(get("/api/v1/usage/export?format=xml"), auth, false)).andReturn();
    assertThat(badFormat.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemCode(badFormat)).isEqualTo("INVALID_EXPORT_FORMAT");

    JsonNode dashboard =
        body(
            mockMvc
                .perform(authed(get("/api/v1/dashboard/summary"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(dashboard.get("aiExpenditure").get("requests").asLong()).isGreaterThanOrEqualTo(1);
    assertThat(dashboard.get("automationActive").asInt()).isZero();
    assertThat(dashboard.get("totalVideos").asInt()).isZero();
    List<String> providerIds = new java.util.ArrayList<>();
    dashboard.get("providerHealth").forEach(entry -> providerIds.add(entry.get("id").asText()));
    assertThat(providerIds).contains(providerId.toString());
    assertThat(dashboard.get("recentActivity").isArray()).isTrue();
    assertThat(dashboard.get("recentActivity").size()).isGreaterThan(0);

    JsonNode activity =
        body(
            mockMvc
                .perform(authed(get("/api/v1/activity"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(activity.isArray()).isTrue();
    assertThat(activity.size()).isGreaterThan(0);
  }

  @Test
  void settingsAreAdminControlledAndDevResetClearsWorkspaceContent() throws Exception {
    Auth auth = loginAdmin();
    JsonNode initial =
        body(
            mockMvc
                .perform(authed(get("/api/v1/settings"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(initial.get("aiBillingMode").asText()).isEqualTo("HYBRID");
    assertThat(initial.get("videoRenderer").asText()).isEqualTo("FFMPEG");
    assertThat(initial.get("encryptionKeyVersion").asText()).isNotBlank();
    assertThat(initial.get("storageBucket").asText()).isNotBlank();

    JsonNode updated =
        body(
            mockMvc
                .perform(
                    authed(put("/api/v1/settings"), auth, true)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"aiBillingMode\":\"BYOK_ONLY\"}"))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(updated.get("aiBillingMode").asText()).isEqualTo("BYOK_ONLY");
    JsonNode reread =
        body(
            mockMvc
                .perform(authed(get("/api/v1/settings"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(reread.get("aiBillingMode").asText()).isEqualTo("BYOK_ONLY");

    MvcResult invalid =
        mockMvc
            .perform(
                authed(put("/api/v1/settings"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"aiBillingMode\":\"FREE\"}"))
            .andReturn();
    assertThat(invalid.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemCode(invalid)).isEqualTo("INVALID_AI_BILLING_MODE");

    AdmissionResult admitted = admit("bill-reset-" + UUID.randomUUID(), "0.020000");
    admissionService.settle(
        new SettlementCommand(
            admitted.reservationId(),
            10,
            5,
            null,
            null,
            new BigDecimal("0.010000"),
            null,
            CostType.ESTIMATED,
            UsageSource.ESTIMATED));
    JsonNode beforeReset =
        body(
            mockMvc
                .perform(authed(get("/api/v1/billing/transactions"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(beforeReset.get("totalElements").asLong()).isGreaterThan(0);

    mockMvc
        .perform(authed(post("/api/v1/settings/reset"), auth, true))
        .andExpect(status().isNoContent());

    JsonNode afterReset =
        body(
            mockMvc
                .perform(authed(get("/api/v1/billing/transactions"), auth, false))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(afterReset.get("totalElements").asLong()).isZero();
    mockMvc
        .perform(authed(get("/api/v1/automation/configurations"), auth, false))
        .andExpect(status().isOk());
  }

  @Test
  void workspaceExportIsSecretFreeAndDeletionRemovesObjects() throws Exception {
    Auth auth = loginAdmin();
    MvcResult exported =
        mockMvc
            .perform(authed(post("/api/v1/workspaces/" + workspaceId + "/export"), auth, true))
            .andExpect(status().isOk())
            .andReturn();
    String exportBody = exported.getResponse().getContentAsString();
    JsonNode document = json.readTree(exportBody);
    assertThat(document.get("exportVersion").asInt()).isEqualTo(1);
    assertThat(document.get("workspaceId").asText()).isEqualTo(workspaceId.toString());
    assertThat(document.get("series").isArray()).isTrue();
    assertThat(document.get("socialAccounts").isArray()).isTrue();
    assertThat(exportBody).doesNotContain(RAW_API_KEY).doesNotContain("encrypted");

    String otherName = "Disposable " + UUID.randomUUID();
    UUID otherId =
        workspaceService.create(adminUserId, otherName, WorkspaceType.LOCAL, "UTC", "USD").id();
    String probeKey = "workspaces/" + otherId + "/probe.bin";
    byte[] probe = "probe".getBytes(StandardCharsets.UTF_8);
    objectStoragePort.put(
        probeKey, new ByteArrayInputStream(probe), probe.length, "application/octet-stream");
    assertThat(objectStoragePort.exists(probeKey)).isTrue();

    mockMvc
        .perform(
            authed(
                    delete("/api/v1/workspaces/" + otherId).param("confirmName", otherName),
                    auth,
                    true)
                .header("X-Workspace-Id", otherId.toString()))
        .andExpect(status().isNoContent());
    assertThat(objectStoragePort.exists(probeKey)).isFalse();
    mockMvc
        .perform(
            authed(get("/api/v1/workspaces/" + otherId), auth, false)
                .header("X-Workspace-Id", otherId.toString()))
        .andExpect(status().isNotFound());
  }
}
