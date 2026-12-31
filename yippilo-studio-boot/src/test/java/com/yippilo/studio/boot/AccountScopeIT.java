package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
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
 * Integration gate for the persona model (P1/P2): account-scoped creator data, admin-only platform
 * endpoints, series mode visibility and permanent account deletion.
 */
@Tag("integration")
@Tag("phase-2")
@AutoConfigureMockMvc
class AccountScopeIT extends AbstractIntegrationTest {

  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";
  private static final String MEMBER_PASSWORD = "member-pass-123456";

  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private PasswordEncoder passwordEncoder;

  private record Csrf(String cookie, String token) {}

  private record Auth(String sessionCookie, Csrf csrf) {}

  private Csrf fetchCsrf() throws Exception {
    MvcResult session =
        mockMvc.perform(get("/api/v1/auth/session")).andExpect(status().isOk()).andReturn();
    JsonNode body = json.readTree(session.getResponse().getContentAsString());
    Cookie xsrf = session.getResponse().getCookie("XSRF-TOKEN");
    assertThat(xsrf).isNotNull();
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
        .as("login: %s", result.getResponse().getContentAsString())
        .isEqualTo(200);
    Cookie sessionCookie = result.getResponse().getCookie("YIPPILO_SESSION");
    assertThat(sessionCookie).isNotNull();
    return new Auth(sessionCookie.getValue(), csrf);
  }

  private UUID createMember(String label) {
    UUID id = UUID.randomUUID();
    String email = label + "-" + id.toString().substring(0, 8) + "@example.com";
    Instant now = Instant.now();
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, role, status,"
                + " email_verified, preferences, failed_login_attempts, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, 'MEMBER', 'ACTIVE', true, '{}'::jsonb, 0, ?, ?)")
        .params(
            id,
            email,
            passwordEncoder.encode(MEMBER_PASSWORD),
            "Member " + label,
            Timestamp.from(now),
            Timestamp.from(now))
        .update();
    return id;
  }

  private Auth memberAuth(String label) throws Exception {
    UUID id = createMember(label);
    String email =
        jdbc.sql("SELECT email FROM users WHERE id = ?").param(id).query(String.class).single();
    return login(email, MEMBER_PASSWORD);
  }

  private MockHttpServletRequestBuilder authed(
      MockHttpServletRequestBuilder builder, Auth auth, boolean unsafe) {
    builder.cookie(new Cookie("YIPPILO_SESSION", auth.sessionCookie()));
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
    return body(result).get("code").asText();
  }

  private String seriesPayload(String name, String mode) {
    return "{"
        + "\"name\":\""
        + name
        + "\","
        + "\"nicheName\":\"Tech\","
        + "\"language\":\"English\","
        + "\"tone\":\"Conversational\","
        + "\"audience\":\"Developers\","
        + "\"targetDurationSeconds\":60,"
        + "\"aspectRatio\":\"9:16\","
        + "\"visualStyle\":\"Cinematic\","
        + "\"approvalMode\":\"FULLY_AUTOMATED\""
        + (mode == null ? "" : ",\"mode\":\"" + mode + "\"")
        + "}";
  }

  @Test
  void adminUsageDashboardRequiresAdminRoleAndAggregatesPlatformWide() throws Exception {
    Auth member = memberAuth("usage-member");
    MvcResult forbidden =
        mockMvc.perform(authed(get("/api/v1/admin/usage/overview"), member, false)).andReturn();
    assertThat(forbidden.getResponse().getStatus()).isEqualTo(403);
    assertThat(problemCode(forbidden)).isEqualTo("ADMIN_ROLE_REQUIRED");

    Auth admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);
    MvcResult ok =
        mockMvc
            .perform(
                authed(
                    get("/api/v1/admin/usage/overview").param("range", "LAST_7_DAYS"),
                    admin,
                    false))
            .andReturn();
    assertThat(ok.getResponse().getStatus())
        .as("overview: %s", ok.getResponse().getContentAsString())
        .isEqualTo(200);
    JsonNode body = body(ok);
    assertThat(body.get("range").asText()).isEqualTo("LAST_7_DAYS");
    assertThat(body.has("videosCreated")).isTrue();
    assertThat(body.has("videosPublished")).isTrue();
    assertThat(body.has("totalSpend")).isTrue();
    assertThat(body.has("avgCostPerVideo")).isTrue();
    assertThat(body.get("byProvider").isArray()).isTrue();
    assertThat(body.get("timeseries").isArray()).isTrue();
  }

  @Test
  void seriesAreScopedToTheirOwnerAndOneTimeRunsStayHiddenFromTheSeriesList() throws Exception {
    Auth memberA = memberAuth("series-a");
    Auth memberB = memberAuth("series-b");

    MvcResult createdA =
        mockMvc
            .perform(
                authed(
                    post("/api/v1/series")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(seriesPayload("Scheduled A", null)),
                    memberA,
                    true))
            .andReturn();
    assertThat(createdA.getResponse().getStatus())
        .as("create series: %s", createdA.getResponse().getContentAsString())
        .isEqualTo(201);
    String seriesA = body(createdA).get("id").asText();
    assertThat(body(createdA).get("mode").asText()).isEqualTo("SERIES");

    MvcResult crossAccount =
        mockMvc.perform(authed(get("/api/v1/series/" + seriesA), memberB, false)).andReturn();
    assertThat(crossAccount.getResponse().getStatus()).isEqualTo(404);

    MvcResult createdQuick =
        mockMvc
            .perform(
                authed(
                    post("/api/v1/series")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(seriesPayload("", "ONE_TIME")),
                    memberA,
                    true))
            .andReturn();
    assertThat(createdQuick.getResponse().getStatus())
        .as("create one-time run: %s", createdQuick.getResponse().getContentAsString())
        .isEqualTo(201);
    assertThat(body(createdQuick).get("mode").asText()).isEqualTo("ONE_TIME");
    assertThat(body(createdQuick).get("name").asText()).startsWith("Quick video ");

    MvcResult defaultList =
        mockMvc.perform(authed(get("/api/v1/series"), memberA, false)).andReturn();
    assertThat(defaultList.getResponse().getContentAsString())
        .contains("Scheduled A")
        .doesNotContain("Quick video");

    MvcResult allList =
        mockMvc
            .perform(authed(get("/api/v1/series").param("mode", "ALL"), memberA, false))
            .andReturn();
    assertThat(allList.getResponse().getContentAsString())
        .contains("Scheduled A")
        .contains("Quick video");

    MvcResult oneTimeList =
        mockMvc
            .perform(authed(get("/api/v1/series").param("mode", "ONE_TIME"), memberA, false))
            .andReturn();
    assertThat(oneTimeList.getResponse().getContentAsString())
        .contains("Quick video")
        .doesNotContain("Scheduled A");
  }

  @Test
  void deletingAnAccountRequiresThePasswordAndRemovesItsContent() throws Exception {
    Auth member = memberAuth("delete-me");
    MvcResult created =
        mockMvc
            .perform(
                authed(
                    post("/api/v1/series")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(seriesPayload("To be deleted", null)),
                    member,
                    true))
            .andReturn();
    assertThat(created.getResponse().getStatus()).isEqualTo(201);

    MvcResult wrongPassword =
        mockMvc
            .perform(
                authed(
                    delete("/api/v1/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"not-the-password\",\"confirm\":\"DELETE\"}"),
                    member,
                    true))
            .andReturn();
    assertThat(wrongPassword.getResponse().getStatus()).isEqualTo(403);
    assertThat(problemCode(wrongPassword)).isEqualTo("INVALID_PASSWORD");

    MvcResult wrongConfirm =
        mockMvc
            .perform(
                authed(
                    delete("/api/v1/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            "{\"password\":\"" + MEMBER_PASSWORD + "\",\"confirm\":\"delete?\"}"),
                    member,
                    true))
            .andReturn();
    assertThat(wrongConfirm.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemCode(wrongConfirm)).isEqualTo("CONFIRMATION_REQUIRED");

    MvcResult deleted =
        mockMvc
            .perform(
                authed(
                    delete("/api/v1/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            "{\"password\":\"" + MEMBER_PASSWORD + "\",\"confirm\":\"DELETE\"}"),
                    member,
                    true))
            .andReturn();
    assertThat(deleted.getResponse().getStatus())
        .as("delete account: %s", deleted.getResponse().getContentAsString())
        .isEqualTo(204);
    assertThat(
            jdbc.sql("SELECT count(*) FROM content_series WHERE name = 'To be deleted'")
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void theLastAdministratorCannotDeleteTheirOwnAccount() throws Exception {
    Auth admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);
    MvcResult result =
        mockMvc
            .perform(
                authed(
                    delete("/api/v1/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            "{\"password\":\"" + ADMIN_PASSWORD + "\",\"confirm\":\"DELETE\"}"),
                    admin,
                    true))
            .andReturn();
    assertThat(result.getResponse().getStatus()).isEqualTo(409);
    assertThat(problemCode(result)).isEqualTo("LAST_ADMIN");
  }
}
