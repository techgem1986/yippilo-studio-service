package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 10 gate (T075): cross-cutting security controls — unauthenticated denial, CSRF, response
 * security headers, SSRF guard, upload validation, secret redaction, OAuth callback replay and
 * confirmation guards for destructive actions, plus cross-workspace isolation.
 */
@Tag("integration")
@Tag("phase-10")
@AutoConfigureMockMvc
class SecurityControlsIT extends AbstractIntegrationTest {

  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";
  private static final String RAW_API_KEY = "sk-live-security-secret-0987654321";
  private static final byte[] PNG_BYTES =
      java.util.Base64.getDecoder()
          .decode(
              "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private WorkspaceService workspaceService;

  private UUID adminUserId;
  private UUID workspaceId;

  @BeforeEach
  void setUp() {
    adminUserId =
        jdbc.sql("SELECT id FROM users WHERE email = 'admin@yippilo.local'")
            .query(UUID.class)
            .single();
    Workspace workspace =
        workspaceService.create(
            adminUserId, "Security Studio " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD");
    workspaceId = workspace.id();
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
    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    Cookie sessionCookie = result.getResponse().getCookie("YIPPILO_SESSION");
    assertThat(sessionCookie).isNotNull();
    return new Auth(sessionCookie.getValue(), csrf);
  }

  private MockHttpServletRequestBuilder authed(
      MockHttpServletRequestBuilder builder, Auth auth, boolean unsafe, UUID workspace) {
    builder
        .cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()))
        .header("X-Workspace-Id", workspace.toString());
    if (unsafe) {
      builder
          .cookie(new Cookie("XSRF-TOKEN", auth.csrf().cookie()))
          .header("X-XSRF-TOKEN", auth.csrf().token());
    }
    return builder;
  }

  private MockHttpServletRequestBuilder authed(
      MockHttpServletRequestBuilder builder, Auth auth, boolean unsafe) {
    return authed(builder, auth, unsafe, workspaceId);
  }

  private MockMultipartHttpServletRequestBuilder authed(
      MockMultipartHttpServletRequestBuilder builder, Auth auth) {
    return builder
        .cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()))
        .header("X-Workspace-Id", workspaceId.toString())
        .cookie(new Cookie("XSRF-TOKEN", auth.csrf().cookie()))
        .header("X-XSRF-TOKEN", auth.csrf().token());
  }

  private String problemCode(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString()).get("code").asText();
  }

  private JsonNode body(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString());
  }

  /** Returns the OpenAI-compatible provider id, registering it when the catalog has none yet. */
  private String registerProvider(Auth auth) throws Exception {
    MvcResult listed =
        mockMvc
            .perform(authed(get("/api/v1/providers"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode providers = body(listed);
    if (providers.isArray()) {
      for (JsonNode provider : providers) {
        if ("openai_compatible".equals(provider.get("providerCode").asText())) {
          return provider.get("id").asText();
        }
      }
    }
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("providerCode", "openai_compatible");
    payload.put("providerName", "Security custom endpoint");
    payload.put("vendor", "Test");
    payload.put("baseUrl", "https://api.example.com/v1");
    payload.put("authType", "API_KEY");
    payload.put("capabilities", List.of("TEXT"));
    MvcResult created =
        mockMvc
            .perform(
                authed(post("/api/v1/providers"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(payload)))
            .andExpect(status().isCreated())
            .andReturn();
    return body(created).get("id").asText();
  }

  @Test
  void unauthenticatedAndCsrfRequestsAreDeniedWithProblemJsonAndSecurityHeaders() throws Exception {
    for (String path :
        List.of(
            "/api/v1/workspaces",
            "/api/v1/dashboard/summary",
            "/api/v1/automation/configurations",
            "/api/v1/billing/accounts",
            "/api/v1/billing/transactions",
            "/api/v1/media",
            "/api/v1/settings",
            "/api/v1/notifications",
            "/api/v1/jobs",
            "/api/v1/videos",
            "/actuator/metrics")) {
      MvcResult result = mockMvc.perform(get(path)).andReturn();
      assertThat(result.getResponse().getStatus()).as("GET %s", path).isEqualTo(401);
      assertThat(result.getResponse().getContentType()).contains("application/problem+json");
      assertThat(problemCode(result)).isEqualTo("UNAUTHENTICATED");
    }

    Auth auth = loginAdmin();
    // An unsafe request without the CSRF header is rejected even with a valid session cookie.
    MvcResult noCsrf =
        mockMvc
            .perform(
                post("/api/v1/workspaces")
                    .cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"No CSRF\"}"))
            .andReturn();
    assertThat(noCsrf.getResponse().getStatus()).isEqualTo(403);
    assertThat(noCsrf.getResponse().getContentType()).contains("application/problem+json");

    MvcResult settings =
        mockMvc
            .perform(authed(get("/api/v1/settings"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(settings.getResponse().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(settings.getResponse().getHeader("X-Frame-Options")).isEqualTo("DENY");
    assertThat(settings.getResponse().getHeader("Referrer-Policy")).isEqualTo("no-referrer");
    assertThat(settings.getResponse().getHeader("Permissions-Policy")).contains("camera=()");
    assertThat(settings.getResponse().getHeader("Content-Security-Policy"))
        .contains("default-src 'none'")
        .contains("frame-ancestors 'none'");
    assertThat(settings.getResponse().getHeader("Cache-Control")).contains("no-store");
  }

  @Test
  void ssrfGuardRejectsUnsafeProviderEndpoints() throws Exception {
    Auth auth = loginAdmin();
    String providerId = registerProvider(auth);

    for (String unsafe :
        List.of(
            "http://169.254.169.254/latest/meta-data",
            "http://10.0.0.5/v1",
            "file:///etc/passwd",
            "https://user:pass@api.example.com/v1")) {
      Map<String, Object> payload = new LinkedHashMap<>();
      payload.put("providerCode", "openai_compatible");
      payload.put("providerName", "Unsafe endpoint");
      payload.put("vendor", "Test");
      payload.put("baseUrl", unsafe);
      payload.put("authType", "API_KEY");
      payload.put("capabilities", List.of("TEXT"));
      MvcResult created =
          mockMvc
              .perform(
                  authed(post("/api/v1/providers"), auth, true)
                      .contentType(MediaType.APPLICATION_JSON)
                      .content(json.writeValueAsString(payload)))
              .andReturn();
      assertThat(created.getResponse().getStatus()).as("baseUrl %s", unsafe).isEqualTo(400);
      assertThat(Set.of("UNSAFE_ENDPOINT", "INVALID_PROVIDER")).contains(problemCode(created));
    }

    MvcResult updated =
        mockMvc
            .perform(
                authed(patch("/api/v1/providers/" + providerId), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"baseUrl\":\"http://192.168.1.10/v1\",\"enabled\":true}"))
            .andReturn();
    assertThat(updated.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemCode(updated)).isEqualTo("UNSAFE_ENDPOINT");
  }

  @Test
  void uploadValidationRejectsDisguisedFilesButAcceptsRealImages() throws Exception {
    Auth auth = loginAdmin();
    MockMultipartFile disguised =
        new MockMultipartFile(
            "file",
            "fake.png",
            MediaType.IMAGE_PNG_VALUE,
            "this is definitely not a PNG".getBytes(StandardCharsets.UTF_8));
    MvcResult rejected =
        mockMvc
            .perform(
                authed(multipart("/api/v1/media/upload").file(disguised), auth)
                    .param("label", "Disguised file"))
            .andReturn();
    assertThat(rejected.getResponse().getStatus()).isEqualTo(400);
    assertThat(
            Set.of(
                "MEDIA_CONTENT_TYPE_MISMATCH", "UNSUPPORTED_MEDIA_TYPE", "INVALID_MEDIA_CONTENT"))
        .contains(problemCode(rejected));

    MockMultipartFile script =
        new MockMultipartFile(
            "file",
            "payload.png",
            "text/html",
            "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
    MvcResult scriptRejected =
        mockMvc
            .perform(
                authed(multipart("/api/v1/media/upload").file(script), auth)
                    .param("label", "HTML payload"))
            .andReturn();
    assertThat(scriptRejected.getResponse().getStatus()).isIn(400, 415);

    MockMultipartFile realImage =
        new MockMultipartFile("file", "pixel.png", MediaType.IMAGE_PNG_VALUE, PNG_BYTES);
    mockMvc
        .perform(
            authed(multipart("/api/v1/media/upload").file(realImage), auth)
                .param("label", "Valid pixel"))
        .andExpect(status().isCreated());
  }

  @Test
  void secretsAreRedactedAndDestructiveActionsRequireConfirmationAndIsolation() throws Exception {
    Auth auth = loginAdmin();
    String providerId = registerProvider(auth);

    Map<String, Object> credential = new LinkedHashMap<>();
    credential.put("providerId", providerId);
    credential.put("credentialName", "security-key-" + UUID.randomUUID());
    credential.put("billingMode", "BYOK");
    credential.put("apiKey", RAW_API_KEY);
    MvcResult created =
        mockMvc
            .perform(
                authed(post("/api/v1/providers/credentials"), auth, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(credential)))
            .andExpect(status().isCreated())
            .andReturn();
    assertThat(created.getResponse().getContentAsString()).doesNotContain(RAW_API_KEY);

    MvcResult listed =
        mockMvc
            .perform(authed(get("/api/v1/providers/credentials"), auth, false))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(listed.getResponse().getContentAsString())
        .doesNotContain(RAW_API_KEY)
        .doesNotContain("encrypted");

    MvcResult exported =
        mockMvc
            .perform(authed(post("/api/v1/workspaces/" + workspaceId + "/export"), auth, true))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(exported.getResponse().getContentAsString())
        .doesNotContain(RAW_API_KEY)
        .doesNotContain("encrypted_secret");

    // Destructive workspace deletion needs the exact name confirmation parameter.
    MvcResult missingConfirm =
        mockMvc
            .perform(authed(delete("/api/v1/workspaces/" + workspaceId), auth, true))
            .andReturn();
    assertThat(missingConfirm.getResponse().getStatus()).isEqualTo(400);
    MvcResult wrongConfirm =
        mockMvc
            .perform(
                authed(
                    delete("/api/v1/workspaces/" + workspaceId).param("confirmName", "wrong name"),
                    auth,
                    true))
            .andReturn();
    assertThat(wrongConfirm.getResponse().getStatus()).isEqualTo(409);
    assertThat(problemCode(wrongConfirm)).isEqualTo("CONFIRMATION_MISMATCH");

    // An OAuth callback with an unknown/replayed state is redirected with an explicit error.
    MvcResult replay =
        mockMvc
            .perform(get("/api/v1/social/youtube/callback?code=abc&state=replayed-state"))
            .andReturn();
    assertThat(replay.getResponse().getStatus()).isEqualTo(302);
    assertThat(replay.getResponse().getHeader("Location")).contains("error=oauth_state_invalid");

    // Cross-workspace isolation: data created in workspace A is invisible from workspace B.
    Auth second = auth;
    UUID otherWorkspace =
        workspaceService
            .create(
                adminUserId,
                "Other Security " + UUID.randomUUID(),
                WorkspaceType.LOCAL,
                "UTC",
                "USD")
            .id();
    Map<String, Object> seriesPayload = new LinkedHashMap<>();
    seriesPayload.put(
        "projectId",
        workspaceService.listProjects(workspaceId, adminUserId).get(0).id().toString());
    seriesPayload.put("name", "Isolation Series " + UUID.randomUUID());
    seriesPayload.put("nicheName", "AI");
    seriesPayload.put("language", "English");
    seriesPayload.put("tone", "Conversational");
    seriesPayload.put("audience", "Test");
    seriesPayload.put("targetDurationSeconds", 30);
    seriesPayload.put("aspectRatio", "9:16");
    seriesPayload.put("visualStyle", "Cinematic");
    seriesPayload.put("approvalMode", "REVIEW_BEFORE_PUBLISH");
    MvcResult seriesCreated =
        mockMvc
            .perform(
                authed(post("/api/v1/series"), second, true)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(seriesPayload)))
            .andExpect(status().isCreated())
            .andReturn();
    String seriesId = body(seriesCreated).get("id").asText();

    MvcResult otherVisibility =
        mockMvc
            .perform(authed(get("/api/v1/automation/configurations"), auth, false, otherWorkspace))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(otherVisibility.getResponse().getContentAsString()).doesNotContain(seriesId);

    MvcResult crossWorkspaceWrite =
        mockMvc
            .perform(
                authed(post("/api/v1/automation/configurations"), auth, true, otherWorkspace)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"seriesId\":\""
                            + seriesId
                            + "\",\"frequency\":\"DAILY\",\"timeOfDay\":\"09:00\",\"timezone\":\"UTC\"}"))
            .andReturn();
    assertThat(crossWorkspaceWrite.getResponse().getStatus()).isEqualTo(404);
  }
}
