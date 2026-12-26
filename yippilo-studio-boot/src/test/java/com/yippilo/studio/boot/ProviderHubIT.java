package com.yippilo.studio.boot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.yippilo.studio.adapters.persistence.provider.JdbcCredentialRepository;
import com.yippilo.studio.adapters.persistence.tx.SpringTransactionRunner;
import com.yippilo.studio.adapters.security.AesGcmSecretCipher;
import com.yippilo.studio.application.provider.EncryptionRotationService;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.KeyRotationResult;
import com.yippilo.studio.domain.provider.ProviderCredential;
import com.yippilo.studio.domain.provider.ValidationStatus;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 3 gate: provider catalog, encrypted workspace credentials, model discovery, task routing,
 * SSRF controls, tenant isolation and key rotation against real PostgreSQL and WireMock provider
 * stubs (no paid provider is called).
 */
@Tag("integration")
@Tag("phase-3")
@AutoConfigureMockMvc
class ProviderHubIT extends AbstractIntegrationTest {

  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";
  private static final String RAW_API_KEY = "sk-live-supersecret-key-1234567890";

  private static WireMockServer wireMock;

  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private JdbcCredentialRepository credentialRepository;
  @Autowired private AuditPort auditPort;
  @Autowired private SpringTransactionRunner transactionRunner;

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
  void resetStubs() {
    wireMock.resetAll();
  }

  private static final String MODELS_JSON =
      "{\"object\":\"list\",\"data\":[{\"id\":\"gpt-4o-mini\"},{\"id\":\"dall-e-3\"}]}";

  private record Csrf(String cookie, String token) {}

  private record Auth(
      String sessionCookie, Csrf csrf, UUID userId, UUID workspaceId, String email) {}

  private Csrf fetchCsrf() throws Exception {
    MvcResult result =
        mockMvc.perform(get("/api/v1/auth/session")).andExpect(status().isOk()).andReturn();
    JsonNode body = json.readTree(result.getResponse().getContentAsString());
    Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
    assertThat(xsrf).as("XSRF-TOKEN cookie issued").isNotNull();
    return new Csrf(xsrf.getValue(), body.get("csrfToken").asText());
  }

  private Auth login(String email, String password) throws Exception {
    Csrf csrf = fetchCsrf();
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
        .as("login status for %s: %s", email, result.getResponse().getContentAsString())
        .isEqualTo(200);
    Cookie session = result.getResponse().getCookie("YIPPILO_SESSION");
    assertThat(session).isNotNull();
    JsonNode body = json.readTree(result.getResponse().getContentAsString());
    return new Auth(
        session.getValue(),
        csrf,
        UUID.fromString(body.get("user").get("id").asText()),
        UUID.fromString(body.get("activeWorkspaceId").asText()),
        email);
  }

  private MockHttpServletRequestBuilder authed(
      MockHttpServletRequestBuilder builder, Auth auth, boolean unsafe) {
    return authed(builder, auth, unsafe, null);
  }

  private MockHttpServletRequestBuilder authed(
      MockHttpServletRequestBuilder builder, Auth auth, boolean unsafe, String workspaceHeader) {
    builder.cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()));
    if (unsafe) {
      builder
          .cookie(new Cookie("XSRF-TOKEN", auth.csrf().cookie()))
          .header("X-XSRF-TOKEN", auth.csrf().token());
    }
    if (workspaceHeader != null) {
      builder.header("X-Workspace-Id", workspaceHeader);
    }
    return builder;
  }

  private JsonNode body(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString());
  }

  private static java.util.List<String> fieldValues(JsonNode array, String field) {
    java.util.List<String> values = new java.util.ArrayList<>();
    if (array != null && array.isArray()) {
      for (int index = 0; index < array.size(); index++) {
        JsonNode value = array.get(index).get(field);
        if (value != null && !value.isNull()) {
          values.add(value.asText());
        }
      }
    }
    return values;
  }

  private String wireBase() {
    return "http://127.0.0.1:" + wireMock.port() + "/v1";
  }

  private void stubModelsOk() {
    wireMock.stubFor(
        com.github.tomakehurst.wiremock.client.WireMock.get(
                com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo("/v1/models"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(MODELS_JSON)));
  }

  private UUID ensureCustomProvider(Auth admin) throws Exception {
    MvcResult list =
        mockMvc
            .perform(authed(get("/api/v1/providers"), admin, false))
            .andExpect(status().isOk())
            .andReturn();
    for (JsonNode provider : body(list)) {
      if ("openai_compatible".equals(provider.get("providerCode").asText())) {
        UUID id = UUID.fromString(provider.get("id").asText());
        mockMvc
            .perform(
                authed(patch("/api/v1/providers/" + id), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"baseUrl\":\"" + wireBase() + "\",\"enabled\":true}"))
            .andExpect(status().isOk());
        return id;
      }
    }
    MvcResult created =
        mockMvc
            .perform(
                authed(post("/api/v1/providers"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"providerCode\":\"openai_compatible\",\"providerName\":\"WireMock"
                            + " OpenAI-compatible\",\"vendor\":\"Test\",\"baseUrl\":\""
                            + wireBase()
                            + "\",\"capabilities\":[\"TEXT\",\"IMAGE\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    return UUID.fromString(body(created).get("id").asText());
  }

  private JsonNode addCredential(
      Auth admin, UUID providerId, String name, String billingMode, String apiKey, String budget)
      throws Exception {
    String payload =
        "{\"providerId\":\""
            + providerId
            + "\",\"credentialName\":\""
            + name
            + "\",\"billingMode\":\""
            + billingMode
            + "\",\"apiKey\":\""
            + apiKey
            + "\""
            + (budget == null ? "" : ",\"monthlyBudgetUsd\":" + budget)
            + "}";
    MvcResult created =
        mockMvc
            .perform(
                authed(post("/api/v1/providers/credentials"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload))
            .andExpect(status().isCreated())
            .andReturn();
    return body(created);
  }

  private UUID createUserRaw(String email, String displayName, String rawPassword) {
    UUID id = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, role, status,"
                + " email_verified, preferences, failed_login_attempts, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, 'MEMBER', 'ACTIVE', true, '{}'::jsonb, 0, ?, ?)")
        .params(id, email, passwordEncoder.encode(rawPassword), displayName, now, now)
        .update();
    return id;
  }

  private void addMemberRaw(UUID workspaceId, UUID userId, String role) {
    jdbc.sql(
            "INSERT INTO workspace_members (workspace_id, user_id, role, status, created_at)"
                + " VALUES (?, ?, ?, 'ACTIVE', now())")
        .params(workspaceId, userId, role)
        .update();
  }

  private UUID createWorkspaceRaw(UUID ownerId, String name) {
    UUID id = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    jdbc.sql(
            "INSERT INTO workspaces (id, name, workspace_type, owner_id, timezone, currency,"
                + " created_at) VALUES (?, ?, 'TEAM', ?, 'UTC', 'USD', ?)")
        .params(id, name, ownerId, now)
        .update();
    addMemberRaw(id, ownerId, "ADMIN");
    return id;
  }

  private Auth loginMemberIn(Auth admin) throws Exception {
    String email = "member-" + UUID.randomUUID() + "@yippilo.local";
    UUID userId = createUserRaw(email, "Provider Member", "member-pass-12345");
    addMemberRaw(admin.workspaceId(), userId, "MEMBER");
    return login(email, "member-pass-12345");
  }

  @Test
  void providersRequireAdminAndApplySsrfRules() throws Exception {
    Auth admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);
    Auth member = loginMemberIn(admin);

    mockMvc
        .perform(
            authed(post("/api/v1/providers"), member, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"providerCode\":\"openai_compatible\",\"providerName\":\"Member attempt\","
                        + "\"baseUrl\":\""
                        + wireBase()
                        + "\"}"))
        .andExpect(status().isForbidden());

    MvcResult list =
        mockMvc
            .perform(authed(get("/api/v1/providers"), member, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(fieldValues(body(list), "providerCode"))
        .contains("google_gemini", "openrouter", "elevenlabs", "cloudflare_workers_ai");

    mockMvc
        .perform(
            authed(post("/api/v1/providers"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"providerCode\":\"not_a_real_adapter\",\"providerName\":\"Unknown\","
                        + "\"baseUrl\":\"https://api.example.com/v1\"}"))
        .andExpect(status().isBadRequest());

    MvcResult unsafePrivate =
        mockMvc
            .perform(
                authed(post("/api/v1/providers"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"providerCode\":\"openai_compatible\",\"providerName\":\"Private\","
                            + "\"baseUrl\":\"http://10.0.0.5/v1\"}"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertThat(body(unsafePrivate).get("code").asText()).isEqualTo("UNSAFE_ENDPOINT");

    mockMvc
        .perform(
            authed(post("/api/v1/providers"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"providerCode\":\"openai_compatible\",\"providerName\":\"Plain HTTP\","
                        + "\"baseUrl\":\"http://8.8.8.8/v1\"}"))
        .andExpect(status().isBadRequest());

    UUID providerId = ensureCustomProvider(admin);
    assertThat(providerId).isNotNull();
    MvcResult details =
        mockMvc
            .perform(authed(get("/api/v1/providers/" + providerId), admin, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(details).get("customEndpoint").asBoolean()).isTrue();
    assertThat(body(details).get("baseUrl").asText()).isEqualTo(wireBase());

    MvcResult duplicate =
        mockMvc
            .perform(
                authed(post("/api/v1/providers"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"providerCode\":\"google_gemini\",\"providerName\":\"Duplicate\","
                            + "\"baseUrl\":\"https://generativelanguage.googleapis.com\"}"))
            .andExpect(status().isConflict())
            .andReturn();
    assertThat(body(duplicate).get("code").asText()).isEqualTo("PROVIDER_CODE_EXISTS");
  }

  @Test
  void credentialsAreEncryptedMaskedValidatedAndWorkspaceIsolated() throws Exception {
    Auth admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);
    UUID providerId = ensureCustomProvider(admin);
    stubModelsOk();

    String credentialName = "openai-key-" + UUID.randomUUID();
    String payload =
        "{\"providerId\":\""
            + providerId
            + "\",\"credentialName\":\""
            + credentialName
            + "\",\"billingMode\":\"BYOK\",\"apiKey\":\""
            + RAW_API_KEY
            + "\",\"monthlyBudgetUsd\":5.00}";
    MvcResult created =
        mockMvc
            .perform(
                authed(post("/api/v1/providers/credentials"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload))
            .andExpect(status().isCreated())
            .andReturn();
    String createdText = created.getResponse().getContentAsString();
    assertThat(createdText).doesNotContain(RAW_API_KEY);
    JsonNode credential = json.readTree(createdText);
    UUID credentialId = UUID.fromString(credential.get("id").asText());
    assertThat(credential.get("maskedSecret").asText()).contains("•").doesNotContain("supersecret");
    assertThat(credential.get("validationStatus").asText()).isEqualTo("UNVALIDATED");
    assertThat(credential.get("monthlyBudgetUsd").asDouble()).isEqualTo(5.0);
    assertThat(credential.get("spentUsd").asDouble()).isZero();

    MvcResult listed =
        mockMvc
            .perform(authed(get("/api/v1/providers/credentials"), admin, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(listed.getResponse().getContentAsString()).doesNotContain(RAW_API_KEY);

    var row =
        jdbc.sql(
                "SELECT encrypted_secret, masked_secret, encryption_key_version, billing_mode"
                    + " FROM provider_credentials WHERE id = ?")
            .param(credentialId)
            .query()
            .singleRow();
    byte[] encrypted = (byte[]) row.get("encrypted_secret");
    assertThat(encrypted).isNotEmpty();
    assertThat(new String(encrypted, StandardCharsets.ISO_8859_1)).doesNotContain(RAW_API_KEY);
    assertThat(row.get("masked_secret")).isNotEqualTo(RAW_API_KEY);
    assertThat(row.get("encryption_key_version")).isEqualTo("k1");

    mockMvc
        .perform(
            authed(post("/api/v1/providers/credentials"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
        .andExpect(status().isConflict());

    Auth member = loginMemberIn(admin);
    mockMvc
        .perform(
            authed(post("/api/v1/providers/credentials"), member, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload.replace(credentialName, "member-attempt")))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(authed(delete("/api/v1/providers/credentials/" + credentialId), member, true))
        .andExpect(status().isForbidden());

    mockMvc
        .perform(
            authed(put("/api/v1/providers/credentials/" + credentialId + "/budget"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"scope\":\"CREDENTIAL\",\"amount\":12.5,\"currency\":\"USD\"}"))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            authed(put("/api/v1/billing/budgets"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"scope\":\"WORKSPACE\",\"targetId\":\""
                        + admin.workspaceId()
                        + "\",\"period\":\"DAILY\",\"amount\":20,\"currency\":\"USD\"}"))
        .andExpect(status().isOk());
    MvcResult budgets =
        mockMvc
            .perform(authed(get("/api/v1/billing/budgets"), admin, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(fieldValues(body(budgets), "scope")).contains("WORKSPACE", "CREDENTIAL");

    MvcResult validated =
        mockMvc
            .perform(
                authed(
                    post("/api/v1/providers/credentials/" + credentialId + "/validate"),
                    admin,
                    true))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(validated).get("validationStatus").asText()).isEqualTo("VALID");
    assertThat(body(validated).get("lastValidatedAt").isNull()).isFalse();

    wireMock.resetAll();
    wireMock.stubFor(
        com.github.tomakehurst.wiremock.client.WireMock.get(
                com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo("/v1/models"))
            .willReturn(aResponse().withStatus(401)));
    MvcResult rejected =
        mockMvc
            .perform(
                authed(
                    post("/api/v1/providers/credentials/" + credentialId + "/validate"),
                    admin,
                    true))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(rejected).get("validationStatus").asText()).isEqualTo("INVALID");

    stubModelsOk();
    mockMvc
        .perform(
            authed(
                post("/api/v1/providers/credentials/" + credentialId + "/validate"), admin, true))
        .andExpect(status().isOk());
    MvcResult health =
        mockMvc
            .perform(authed(post("/api/v1/providers/" + providerId + "/health"), admin, true))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(health).get("health").asText()).isEqualTo("HEALTHY");
    assertThat(body(health).get("latencyMs").asInt()).isGreaterThanOrEqualTo(0);

    String outsiderEmail = "outsider-" + UUID.randomUUID() + "@yippilo.local";
    UUID outsiderId = createUserRaw(outsiderEmail, "Outsider", "member-pass-12345");
    UUID outsiderWorkspace = createWorkspaceRaw(outsiderId, "Outsider Workspace");
    Auth outsider = login(outsiderEmail, "member-pass-12345");
    mockMvc
        .perform(
            authed(
                get("/api/v1/providers/credentials"),
                outsider,
                false,
                admin.workspaceId().toString()))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            authed(
                post("/api/v1/providers/credentials/" + credentialId + "/validate"),
                outsider,
                true,
                outsiderWorkspace.toString()))
        .andExpect(status().isNotFound());
    mockMvc
        .perform(authed(get("/api/v1/providers/credentials"), outsider, false, "not-a-uuid"))
        .andExpect(status().isBadRequest());
    MvcResult outsiderCredentials =
        mockMvc
            .perform(
                authed(
                    get("/api/v1/providers/credentials"),
                    outsider,
                    false,
                    outsiderWorkspace.toString()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(outsiderCredentials).size()).isZero();

    mockMvc
        .perform(authed(delete("/api/v1/providers/credentials/" + credentialId), admin, true))
        .andExpect(status().isNoContent());
    assertThat(
            jdbc.sql("SELECT count(*) FROM provider_credentials WHERE id = ?")
                .param(credentialId)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM budget_limits WHERE scope = 'CREDENTIAL'"
                        + " AND target_id = ?")
                .param(credentialId)
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void modelsAreDiscoveredToggledAndValidatedRoutingIsEnforced() throws Exception {
    Auth admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);
    UUID providerId = ensureCustomProvider(admin);
    stubModelsOk();
    JsonNode credential =
        addCredential(admin, providerId, "routing-" + UUID.randomUUID(), "BYOK", RAW_API_KEY, null);
    UUID credentialId = UUID.fromString(credential.get("id").asText());
    mockMvc
        .perform(
            authed(
                post("/api/v1/providers/credentials/" + credentialId + "/validate"), admin, true))
        .andExpect(status().isOk());

    MvcResult discovered =
        mockMvc
            .perform(
                authed(post("/api/v1/providers/" + providerId + "/models/discover"), admin, true))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode discovery = body(discovered);
    assertThat(discovery.get("source").asText()).isEqualTo("REMOTE_API");
    assertThat(discovery.get("discovered").asInt()).isGreaterThanOrEqualTo(2);
    UUID textModelId = null;
    UUID imageModelId = null;
    for (JsonNode model : discovery.get("models")) {
      if ("gpt-4o-mini".equals(model.get("externalModelId").asText())) {
        textModelId = UUID.fromString(model.get("id").asText());
      }
      if ("dall-e-3".equals(model.get("externalModelId").asText())) {
        imageModelId = UUID.fromString(model.get("id").asText());
      }
    }
    assertThat(textModelId).isNotNull();
    assertThat(imageModelId).isNotNull();

    // Operator capability override: dall-e-3 can be tagged also TEXT for the text route and
    // the change is persisted (FR-AI-006). A capability the adapter does not implement is rejected.
    MvcResult retagged =
        mockMvc
            .perform(
                authed(put("/api/v1/models/" + imageModelId + "/capabilities"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"capabilities\":[\"TEXT\",\"IMAGE\"]}"))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode retaggedBody = body(retagged);
    assertThat(retaggedBody.get("capabilitiesSource").asText()).isEqualTo("CONFIGURED");
    assertThat(retaggedBody.get("capabilities").toString()).contains("TEXT").contains("IMAGE");
    mockMvc
        .perform(
            authed(put("/api/v1/models/" + imageModelId + "/capabilities"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"capabilities\":[\"MUSIC\"]}"))
        .andExpect(status().isBadRequest());
    mockMvc
        .perform(
            authed(put("/api/v1/models/" + imageModelId + "/capabilities"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"capabilities\":[\"IMAGE\"]}"))
        .andExpect(status().isOk());
    mockMvc
        .perform(
            authed(put("/api/v1/models/" + imageModelId + "/capabilities"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"capabilities\":[]}"))
        .andExpect(status().isBadRequest());

    MvcResult disabled =
        mockMvc
            .perform(
                authed(patch("/api/v1/models/" + textModelId), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"enabled\":false}"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(disabled).get("enabled").asBoolean()).isFalse();

    mockMvc
        .perform(
            authed(put("/api/v1/models/task-mapping"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"task\":\"TOPIC_IDEATION\",\"modelId\":\"" + textModelId + "\"}"))
        .andExpect(status().isBadRequest());

    mockMvc
        .perform(
            authed(patch("/api/v1/models/" + textModelId), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}"))
        .andExpect(status().isOk());

    MvcResult routed =
        mockMvc
            .perform(
                authed(put("/api/v1/models/task-mapping"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"task\":\"TOPIC_IDEATION\",\"modelId\":\""
                            + textModelId
                            + "\",\"timeoutSeconds\":45,\"maxRetries\":2}"))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode mapping = body(routed);
    assertThat(mapping.get("task").asText()).isEqualTo("TOPIC_IDEATION");
    assertThat(mapping.get("modelId").asText()).isEqualTo(textModelId.toString());
    assertThat(mapping.get("providerId").asText()).isEqualTo(providerId.toString());
    assertThat(mapping.get("timeoutSeconds").asInt()).isEqualTo(45);
    assertThat(mapping.get("maxRetries").asInt()).isEqualTo(2);

    MvcResult mismatched =
        mockMvc
            .perform(
                authed(put("/api/v1/models/task-mapping"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"task\":\"TOPIC_IDEATION\",\"modelId\":\"" + imageModelId + "\"}"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertThat(body(mismatched).get("code").asText()).isEqualTo("MODEL_CAPABILITY_MISMATCH");

    MvcResult fallbackWithoutPrimary =
        mockMvc
            .perform(
                authed(put("/api/v1/models/task-mapping"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"task\":\"TOPIC_IDEATION\",\"modelId\":null,\"fallbackModelId\":\""
                            + textModelId
                            + "\"}"))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertThat(body(fallbackWithoutPrimary).get("code").asText())
        .isEqualTo("FALLBACK_REQUIRES_PRIMARY");

    mockMvc
        .perform(
            authed(put("/api/v1/models/task-mapping"), admin, true)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"task\":\"NOT_A_TASK\",\"modelId\":\"" + textModelId + "\"}"))
        .andExpect(status().isBadRequest());

    MvcResult cleared =
        mockMvc
            .perform(
                authed(put("/api/v1/models/task-mapping"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"task\":\"TOPIC_IDEATION\",\"modelId\":null}"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(cleared).get("modelId").isNull()).isTrue();

    MvcResult mappings =
        mockMvc
            .perform(authed(get("/api/v1/models/task-mapping"), admin, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(mappings).size()).isEqualTo(7);

    mockMvc
        .perform(authed(delete("/api/v1/providers/credentials/" + credentialId), admin, true))
        .andExpect(status().isNoContent());
    MvcResult notValidated =
        mockMvc
            .perform(
                authed(put("/api/v1/models/task-mapping"), admin, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"task\":\"TOPIC_IDEATION\",\"modelId\":\"" + textModelId + "\"}"))
            .andExpect(status().isConflict())
            .andReturn();
    assertThat(body(notValidated).get("code").asText()).isEqualTo("CREDENTIAL_NOT_VALIDATED");
  }

  @Test
  void keyRotationReencryptsLegacyCredentialsAndRequiresAdmin() throws Exception {
    Auth admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);
    UUID providerId = ensureCustomProvider(admin);
    String keyK1 =
        Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    String keyK2 =
        Base64.getEncoder()
            .encodeToString("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8));

    UUID legacyWorkspace = createWorkspaceRaw(admin.userId(), "Legacy Key Workspace");
    AesGcmSecretCipher k1Cipher = new AesGcmSecretCipher("k1:" + keyK1, "k1");
    SecretCipher.EncryptedSecret legacy =
        k1Cipher.encrypt("legacy-secret-key-123", legacyWorkspace + "|" + providerId);
    UUID legacyCredentialId = UUID.randomUUID();
    Instant now = Instant.now();
    credentialRepository.insert(
        new ProviderCredential(
            legacyCredentialId,
            legacyWorkspace,
            providerId,
            "legacy-key",
            BillingMode.BYOK,
            legacy.ciphertext(),
            "lega••••••••-123",
            "k1",
            ValidationStatus.VALID,
            null,
            true,
            admin.userId(),
            now,
            now));

    AesGcmSecretCipher rotatedCipher = new AesGcmSecretCipher("k1:" + keyK1 + ",k2:" + keyK2, "k2");
    EncryptionRotationService rotationService =
        new EncryptionRotationService(
            workspaceService,
            credentialRepository,
            rotatedCipher,
            transactionRunner,
            auditPort,
            Clock.systemUTC());
    KeyRotationResult result = rotationService.rotate(admin.userId(), legacyWorkspace);
    assertThat(result.activeKeyVersion()).isEqualTo("k2");
    assertThat(result.previousKeyVersion()).isEqualTo("k1");
    assertThat(result.reencryptedCredentials()).isEqualTo(1);

    ProviderCredential stored = credentialRepository.findById(legacyCredentialId).orElseThrow();
    assertThat(stored.encryptionKeyVersion()).isEqualTo("k2");
    assertThat(
            rotatedCipher.decrypt(
                stored.encryptedSecret(), "k2", legacyWorkspace + "|" + providerId))
        .isEqualTo("legacy-secret-key-123");

    MvcResult endpoint =
        mockMvc
            .perform(
                authed(
                    post("/api/v1/settings/encryption/rotate"),
                    admin,
                    true,
                    admin.workspaceId().toString()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(endpoint).get("activeKeyVersion").asText()).isEqualTo("k1");
    assertThat(body(endpoint).get("reencryptedCredentials").asInt()).isZero();

    Auth member = loginMemberIn(admin);
    mockMvc
        .perform(
            authed(
                post("/api/v1/settings/encryption/rotate"),
                member,
                true,
                admin.workspaceId().toString()))
        .andExpect(status().isForbidden());
  }
}
