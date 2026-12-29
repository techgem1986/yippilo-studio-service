package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yippilo.studio.adapters.mail.CapturingMailAdapter;
import com.yippilo.studio.adapters.persistence.JdbcAuditAdapter;
import com.yippilo.studio.adapters.persistence.identity.JdbcUserRepository;
import com.yippilo.studio.adapters.persistence.tx.SpringTransactionRunner;
import com.yippilo.studio.adapters.persistence.workspace.JdbcMembershipRepository;
import com.yippilo.studio.adapters.persistence.workspace.JdbcProjectRepository;
import com.yippilo.studio.adapters.persistence.workspace.JdbcWorkspaceRepository;
import com.yippilo.studio.adapters.security.SpringPasswordHasher;
import com.yippilo.studio.application.identity.IdentityBootstrapService;
import com.yippilo.studio.application.identity.IdentityService;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.UuidIdGenerator;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.identity.UserRole;
import jakarta.servlet.http.Cookie;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 2 gate: identity, database-backed sessions, CSRF, workspaces/projects, role enforcement and
 * tenant isolation against real PostgreSQL 19 and RabbitMQ 4.4.2.
 */
@Tag("integration")
@Tag("phase-2")
@AutoConfigureMockMvc
class IdentityAndWorkspaceIT extends AbstractIntegrationTest {

  private static final String ADMIN_EMAIL = "admin@yippilo.local";
  private static final String ADMIN_PASSWORD = "yippilo-test-pass-123";

  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private CapturingMailAdapter mailAdapter;
  @Autowired private IdentityService identityService;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private DataSource dataSource;
  @Autowired private Environment environment;

  // --- helpers ---

  private record Csrf(String cookie, String token) {}

  private Csrf fetchCsrf() throws Exception {
    MvcResult result =
        mockMvc.perform(get("/api/v1/auth/session")).andExpect(status().isOk()).andReturn();
    JsonNode body = json.readTree(result.getResponse().getContentAsString());
    Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
    assertThat(xsrf).as("XSRF-TOKEN cookie issued").isNotNull();
    return new Csrf(xsrf.getValue(), body.get("csrfToken").asText());
  }

  private record LoginResult(String sessionCookie, JsonNode body) {}

  private LoginResult login(String email, String password) throws Exception {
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
    Cookie sessionCookie = result.getResponse().getCookie("YIPPILO_SESSION");
    assertThat(sessionCookie).as("database-backed session cookie").isNotNull();
    return new LoginResult(
        sessionCookie.getValue(), json.readTree(result.getResponse().getContentAsString()));
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder authed(
      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
      String sessionCookie,
      boolean unsafe,
      Csrf csrf) {
    builder.cookie(new Cookie("YIPPILO_SESSION", sessionCookie));
    if (unsafe) {
      builder.cookie(new Cookie("XSRF-TOKEN", csrf.cookie())).header("X-XSRF-TOKEN", csrf.token());
    }
    return builder;
  }

  private JsonNode body(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString());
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

  private UUID createWorkspaceRaw(UUID ownerId, String name) {
    UUID id = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    jdbc.sql(
            "INSERT INTO workspaces (id, name, workspace_type, owner_id, timezone, currency,"
                + " created_at) VALUES (?, ?, 'TEAM', ?, 'UTC', 'USD', ?)")
        .params(id, name, ownerId, now)
        .update();
    jdbc.sql(
            "INSERT INTO workspace_members (workspace_id, user_id, role, status, created_at)"
                + " VALUES (?, ?, 'ADMIN', 'ACTIVE', ?)")
        .params(id, ownerId, now)
        .update();
    return id;
  }

  @Test
  void sessionEndpointIsPublicAndLoginPersistsInDatabaseBackedSession() throws Exception {
    Csrf csrf = fetchCsrf();
    MvcResult anonymous =
        mockMvc.perform(get("/api/v1/auth/session")).andExpect(status().isOk()).andReturn();
    assertThat(body(anonymous).get("authenticated").asBoolean()).isFalse();

    LoginResult login = login(ADMIN_EMAIL, ADMIN_PASSWORD);
    assertThat(login.body().get("authenticated").asBoolean()).isTrue();
    assertThat(login.body().get("user").get("email").asText()).isEqualTo(ADMIN_EMAIL);
    assertThat(login.body().get("user").has("passwordHash")).isFalse();
    UUID activeWorkspaceId = UUID.fromString(login.body().get("activeWorkspaceId").asText());
    assertThat(login.body().get("csrfToken").asText()).isNotBlank();

    Long sessions = jdbc.sql("SELECT count(*) FROM spring_session").query(Long.class).single();
    assertThat(sessions).isNotNull().isPositive();

    MvcResult me =
        mockMvc
            .perform(authed(get("/api/v1/users/me"), login.sessionCookie(), false, csrf))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(me).get("email").asText()).isEqualTo(ADMIN_EMAIL);

    MvcResult session =
        mockMvc
            .perform(authed(get("/api/v1/auth/session"), login.sessionCookie(), false, csrf))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(session).get("authenticated").asBoolean()).isTrue();
    assertThat(UUID.fromString(body(session).get("activeWorkspaceId").asText()))
        .isEqualTo(activeWorkspaceId);

    mockMvc
        .perform(authed(post("/api/v1/auth/logout"), login.sessionCookie(), true, csrf))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(authed(get("/api/v1/users/me"), login.sessionCookie(), false, csrf))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void invalidCredentialsAreRejectedAndUnsafeRequestsRequireCsrf() throws Exception {
    Csrf csrf = fetchCsrf();
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"wrong-password\"}"))
        .andExpect(status().isForbidden());

    MvcResult denied =
        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .cookie(new Cookie("XSRF-TOKEN", csrf.cookie()))
                    .header("X-XSRF-TOKEN", csrf.token())
                    .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"wrong-password\"}"))
            .andExpect(status().isUnauthorized())
            .andReturn();
    assertThat(body(denied).get("code").asText()).isEqualTo("INVALID_CREDENTIALS");
  }

  @Test
  void registrationIsDisabledByDefault() throws Exception {
    Csrf csrf = fetchCsrf();
    MvcResult result =
        mockMvc
            .perform(
                post("/api/v1/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .cookie(new Cookie("XSRF-TOKEN", csrf.cookie()))
                    .header("X-XSRF-TOKEN", csrf.token())
                    .content(
                        "{\"email\":\"new@yippilo.local\",\"password\":\"a-strong-password\",\"displayName\":\"New User\"}"))
            .andExpect(status().isForbidden())
            .andReturn();
    assertThat(body(result).get("code").asText()).isEqualTo("REGISTRATION_DISABLED");
  }

  @Test
  void workspaceUpdatesPersistAndAreReadBack() throws Exception {
    Csrf csrf = fetchCsrf();
    LoginResult admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);

    MvcResult listed =
        mockMvc
            .perform(authed(get("/api/v1/workspaces"), admin.sessionCookie(), false, csrf))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode page = body(listed);
    assertThat(page.get("totalElements").asLong()).isGreaterThanOrEqualTo(1);
    UUID workspaceId = UUID.fromString(page.get("items").get(0).get("id").asText());

    MvcResult updated =
        mockMvc
            .perform(
                authed(put("/api/v1/workspaces/" + workspaceId), admin.sessionCookie(), true, csrf)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"name\":\"Renamed Workspace\",\"timezone\":\"Asia/Kolkata\",\"currency\":\"EUR\"}"))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode updatedBody = body(updated);
    assertThat(updatedBody.get("name").asText()).isEqualTo("Renamed Workspace");
    assertThat(updatedBody.get("currency").asText()).isEqualTo("EUR");
    assertThat(updatedBody.get("role").asText()).isEqualTo("ADMIN");

    MvcResult readBack =
        mockMvc
            .perform(
                authed(
                    get("/api/v1/workspaces/" + workspaceId), admin.sessionCookie(), false, csrf))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(readBack).get("name").asText()).isEqualTo("Renamed Workspace");
    assertThat(body(readBack).get("timezone").asText()).isEqualTo("Asia/Kolkata");

    String storedName =
        jdbc.sql("SELECT name FROM workspaces WHERE id = ?")
            .param(workspaceId)
            .query(String.class)
            .single();
    assertThat(storedName).isEqualTo("Renamed Workspace");
  }

  @Test
  void projectsAreCreatedListedRenamedAndDeletedWithConfirmation() throws Exception {
    Csrf csrf = fetchCsrf();
    LoginResult admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);
    UUID workspaceId = UUID.fromString(admin.body().get("activeWorkspaceId").asText());

    MvcResult created =
        mockMvc
            .perform(
                authed(
                        post("/api/v1/workspaces/" + workspaceId + "/projects"),
                        admin.sessionCookie(),
                        true,
                        csrf)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"Product Launch\"}"))
            .andExpect(status().isCreated())
            .andReturn();
    UUID projectId = UUID.fromString(body(created).get("id").asText());

    mockMvc
        .perform(
            authed(
                    post("/api/v1/workspaces/" + workspaceId + "/projects"),
                    admin.sessionCookie(),
                    true,
                    csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"product launch\"}"))
        .andExpect(status().isConflict());

    MvcResult projects =
        mockMvc
            .perform(
                authed(
                    get("/api/v1/workspaces/" + workspaceId + "/projects"),
                    admin.sessionCookie(),
                    false,
                    csrf))
            .andExpect(status().isOk())
            .andReturn();
    JsonNode list = body(projects);
    boolean found = false;
    for (JsonNode node : list) {
      if (node.get("id").asText().equals(projectId.toString())) {
        found = true;
      }
    }
    assertThat(found).isTrue();

    mockMvc
        .perform(
            authed(put("/api/v1/projects/" + projectId), admin.sessionCookie(), true, csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Launch 2027\"}"))
        .andExpect(status().isOk());

    mockMvc
        .perform(
            authed(
                delete("/api/v1/projects/" + projectId + "?confirmName=Wrong"),
                admin.sessionCookie(),
                true,
                csrf))
        .andExpect(status().isConflict());

    mockMvc
        .perform(
            authed(
                delete("/api/v1/projects/" + projectId + "?confirmName=Launch 2027"),
                admin.sessionCookie(),
                true,
                csrf))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(authed(get("/api/v1/projects/" + projectId), admin.sessionCookie(), false, csrf))
        .andExpect(status().isNotFound());
  }

  @Test
  void passwordResetRotatesCredentialsAndRevokesExistingSessions() throws Exception {
    Csrf csrf = fetchCsrf();
    String email = "reset-" + UUID.randomUUID() + "@yippilo.local";
    UUID userId = createUserRaw(email, "Reset User");
    LoginResult before = login(email, "member-pass-12345");

    String newEmail = "changed-" + UUID.randomUUID() + "@yippilo.local";
    mockMvc
        .perform(
            authed(put("/api/v1/users/me"), before.sessionCookie(), true, csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + newEmail + "\"}"))
        .andExpect(status().isOk());

    mailAdapter.clear();
    mockMvc
        .perform(
            post("/api/v1/auth/password-reset/request")
                .contentType(MediaType.APPLICATION_JSON)
                .cookie(new Cookie("XSRF-TOKEN", csrf.cookie()))
                .header("X-XSRF-TOKEN", csrf.token())
                .content("{\"email\":\"" + newEmail + "\"}"))
        .andExpect(status().isAccepted());

    String token =
        mailAdapter.captured().stream()
            .filter(message -> message.to().equals(newEmail))
            .filter(message -> message.subject().toLowerCase().contains("reset"))
            .findFirst()
            .map(message -> message.text().split("\\R", 2)[0].replaceFirst("^.*: ", "").trim())
            .orElseThrow();

    String newPassword = "rotated-pass-98765";
    mockMvc
        .perform(
            post("/api/v1/auth/password-reset/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .cookie(new Cookie("XSRF-TOKEN", csrf.cookie()))
                .header("X-XSRF-TOKEN", csrf.token())
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + newPassword + "\"}"))
        .andExpect(status().isNoContent());

    // The reset token is single-use.
    mockMvc
        .perform(
            post("/api/v1/auth/password-reset/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .cookie(new Cookie("XSRF-TOKEN", csrf.cookie()))
                .header("X-XSRF-TOKEN", csrf.token())
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"another-pass-12345\"}"))
        .andExpect(status().isBadRequest());

    // Existing sessions for that user were revoked; old password no longer works; new one does.
    mockMvc
        .perform(authed(get("/api/v1/users/me"), before.sessionCookie(), false, csrf))
        .andExpect(status().isUnauthorized());
    MvcResult oldPassword =
        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .cookie(new Cookie("XSRF-TOKEN", csrf.cookie()))
                    .header("X-XSRF-TOKEN", csrf.token())
                    .content("{\"email\":\"" + newEmail + "\",\"password\":\"member-pass-12345\"}"))
            .andReturn();
    assertThat(oldPassword.getResponse().getStatus()).isEqualTo(401);
    LoginResult after = login(newEmail, newPassword);
    assertThat(after.body().get("user").get("id").asText()).isEqualTo(userId.toString());
  }

  @Test
  void profileUpdatePersistsAndRejectsDuplicateEmail() throws Exception {
    Csrf csrf = fetchCsrf();
    String email = "profile-" + UUID.randomUUID() + "@yippilo.local";
    createUserRaw(email, "Profile User");
    LoginResult login = login(email, "member-pass-12345");

    MvcResult updated =
        mockMvc
            .perform(
                authed(put("/api/v1/users/me"), login.sessionCookie(), true, csrf)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"displayName\":\"Updated Name\",\"preferences\":{\"theme\":\"light\",\"locale\":\"en-GB\"}}"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(updated).get("displayName").asText()).isEqualTo("Updated Name");
    assertThat(body(updated).get("preferences").get("theme").asText()).isEqualTo("light");

    MvcResult read =
        mockMvc
            .perform(authed(get("/api/v1/users/me"), login.sessionCookie(), false, csrf))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(body(read).get("displayName").asText()).isEqualTo("Updated Name");

    mockMvc
        .perform(
            authed(put("/api/v1/users/me"), login.sessionCookie(), true, csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + ADMIN_EMAIL + "\"}"))
        .andExpect(status().isConflict());
  }

  @Test
  void longEmailCanCreateARevocableSession() throws Exception {
    String email = "a".repeat(60) + "@" + "b".repeat(50) + ".example";
    createUserRaw(email, "Long Email");
    LoginResult login = login(email, "member-pass-12345");
    assertThat(login.body().get("user").get("email").asText()).isEqualTo(email);
    mockMvc
        .perform(authed(get("/api/v1/users/me"), login.sessionCookie(), false, fetchCsrf()))
        .andExpect(status().isOk());
  }

  @Test
  void failedLoginAttemptsRemainCommittedAndLockTheAccount() {
    String email = "lockout-" + UUID.randomUUID() + "@yippilo.local";
    UUID userId = createUserRaw(email, "Lockout User");
    for (int attempt = 0; attempt < 5; attempt++) {
      assertThatThrownBy(() -> identityService.authenticate(email, "wrong-password"))
          .isInstanceOf(ApplicationException.class)
          .extracting(exception -> ((ApplicationException) exception).code())
          .isEqualTo("INVALID_CREDENTIALS");
    }
    assertThat(
            jdbc.sql("SELECT failed_login_attempts FROM users WHERE id = ?")
                .param(userId)
                .query(Integer.class)
                .single())
        .isEqualTo(5);
    assertThatThrownBy(() -> identityService.authenticate(email, "member-pass-12345"))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("ACCOUNT_LOCKED");
  }

  @Test
  void workspaceMembershipEnforcesTenantAndAdministratorBoundaries() throws Exception {
    Csrf csrf = fetchCsrf();
    String ownerEmail = "owner-" + UUID.randomUUID() + "@yippilo.local";
    String memberEmail = "member-" + UUID.randomUUID() + "@yippilo.local";
    String outsiderEmail = "outsider-" + UUID.randomUUID() + "@yippilo.local";
    UUID ownerId = createUserRaw(ownerEmail, "Owner");
    UUID memberId = createUserRaw(memberEmail, "Member");
    createUserRaw(outsiderEmail, "Outsider");
    UUID workspaceId = createWorkspaceRaw(ownerId, "Isolated Workspace");
    jdbc.sql(
            "INSERT INTO workspace_members (workspace_id, user_id, role, status)"
                + " VALUES (?, ?, 'MEMBER', 'ACTIVE')")
        .params(workspaceId, memberId)
        .update();
    LoginResult owner = login(ownerEmail, "member-pass-12345");
    LoginResult member = login(memberEmail, "member-pass-12345");
    LoginResult outsider = login(outsiderEmail, "member-pass-12345");

    mockMvc
        .perform(
            authed(get("/api/v1/workspaces/" + workspaceId), outsider.sessionCookie(), false, csrf))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            authed(put("/api/v1/workspaces/" + workspaceId), member.sessionCookie(), true, csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Unauthorized\"}"))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            authed(
                    post("/api/v1/workspaces/" + workspaceId + "/members"),
                    owner.sessionCookie(),
                    true,
                    csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + ownerEmail + "\",\"role\":\"MEMBER\"}"))
        .andExpect(status().isConflict());
  }

  @Test
  void loginCannotOverwriteAConcurrentPasswordChange() throws Exception {
    String email = "race-" + UUID.randomUUID() + "@yippilo.local";
    UUID userId = createUserRaw(email, "Race User");
    try (Connection connection = dataSource.getConnection();
        var executor = Executors.newSingleThreadExecutor()) {
      connection.setAutoCommit(false);
      try {
        try (var lock =
            connection.prepareStatement("SELECT id FROM users WHERE id = ? FOR UPDATE")) {
          lock.setObject(1, userId);
          lock.executeQuery().close();
        }
        var login =
            executor.submit(() -> {
              try {
                identityService.authenticate(email, "member-pass-12345");
                return "authenticated";
              } catch (ApplicationException exception) {
                return exception.code();
              }
            });
        awaitDatabaseLockCount(1);
        try (var update =
            connection.prepareStatement("UPDATE users SET password_hash = ? WHERE id = ?")) {
          update.setString(1, passwordEncoder.encode("new-secure-password"));
          update.setObject(2, userId);
          update.executeUpdate();
        }
        connection.commit();
        assertThat(login.get(10, TimeUnit.SECONDS)).isEqualTo("INVALID_CREDENTIALS");
        assertThat(identityService.authenticate(email, "new-secure-password").id())
            .isEqualTo(userId);
      } finally {
        connection.rollback();
        executor.shutdownNow();
      }
    }
  }

  @Test
  void resetTokenCanBeConsumedOnlyOnceConcurrently() throws Exception {
    String email = "token-race-" + UUID.randomUUID() + "@yippilo.local";
    UUID userId = createUserRaw(email, "Token Race");
    mailAdapter.clear();
    identityService.requestPasswordReset(email);
    String token =
        mailAdapter.captured().stream()
            .filter(message -> message.to().equals(email))
            .findFirst()
            .orElseThrow()
            .text()
            .split("\\R", 2)[0]
            .replaceFirst("^.*: ", "")
            .trim();

    try (Connection connection = dataSource.getConnection();
        var executor = Executors.newFixedThreadPool(2)) {
      connection.setAutoCommit(false);
      try {
        try (var lock =
            connection.prepareStatement("SELECT id FROM users WHERE id = ? FOR UPDATE")) {
          lock.setObject(1, userId);
          lock.executeQuery().close();
        }
        CountDownLatch start = new CountDownLatch(1);
        var results =
            List.of(
                executor.submit(() -> resetAfter(start, token, "new-password-111")),
                executor.submit(() -> resetAfter(start, token, "new-password-222")));
        start.countDown();
        awaitDatabaseLockCount(2);
        connection.commit();
        assertThat(
                List.of(
                    results.get(0).get(10, TimeUnit.SECONDS),
                    results.get(1).get(10, TimeUnit.SECONDS)))
            .containsExactlyInAnyOrder("OK", "INVALID_TOKEN");
      } finally {
        connection.rollback();
        executor.shutdownNow();
      }
    }
  }

  @Test
  void concurrentDemotionsCannotRemoveAllAdministrators() throws Exception {
    String firstEmail = "admin-a-" + UUID.randomUUID() + "@yippilo.local";
    String secondEmail = "admin-b-" + UUID.randomUUID() + "@yippilo.local";
    UUID firstId = createUserRaw(firstEmail, "First Admin");
    UUID secondId = createUserRaw(secondEmail, "Second Admin");
    UUID workspaceId = createWorkspaceRaw(firstId, "Concurrent Demotion");
    jdbc.sql(
            "INSERT INTO workspace_members (workspace_id, user_id, role, status)"
                + " VALUES (?, ?, 'ADMIN', 'ACTIVE')")
        .params(workspaceId, secondId)
        .update();
    try (var executor = Executors.newFixedThreadPool(2)) {
      CountDownLatch start = new CountDownLatch(1);
      var first = executor.submit(() -> demoteAfter(start, workspaceId, firstId, firstEmail));
      var second = executor.submit(() -> demoteAfter(start, workspaceId, secondId, secondEmail));
      start.countDown();
      assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder("OK", "LAST_ADMIN_REQUIRED");
      Long admins =
          jdbc.sql(
                  "SELECT count(*) FROM workspace_members WHERE workspace_id = ? AND role = 'ADMIN'")
              .param(workspaceId)
              .query(Long.class)
              .single();
      assertThat(admins).isEqualTo(1);
    }
  }

  @Test
  void migrationInvalidatesLegacySessionsAndConcurrentBootstrapCreatesOneAdmin() throws Exception {
    String schema = "bootstrap_" + UUID.randomUUID().toString().replace("-", "");
    jdbc.sql("CREATE SCHEMA " + schema).update();
    try {
      String url = environment.getRequiredProperty("spring.datasource.url");
      DriverManagerDataSource scopedDataSource = new DriverManagerDataSource();
      scopedDataSource.setUrl(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema);
      scopedDataSource.setUsername(environment.getRequiredProperty("spring.datasource.username"));
      scopedDataSource.setPassword(environment.getRequiredProperty("spring.datasource.password"));
      Flyway.configure().dataSource(scopedDataSource).schemas(schema).target("2").load().migrate();
      JdbcClient scopedJdbc = JdbcClient.create(scopedDataSource);
      scopedJdbc
          .sql(
              "INSERT INTO spring_session (primary_id, session_id, creation_time, last_access_time,"
                  + " max_inactive_interval, expiry_time, principal_name)"
                  + " VALUES (?, ?, 1, 1, 1800, 9999999999999, 'old-email@example.test')")
          .params(UUID.randomUUID().toString(), UUID.randomUUID().toString())
          .update();
      Flyway.configure().dataSource(scopedDataSource).schemas(schema).load().migrate();
      assertThat(scopedJdbc.sql("SELECT count(*) FROM spring_session").query(Long.class).single())
          .isZero();

      var ids = new UuidIdGenerator();
      var bootstrap =
          new IdentityBootstrapService(
              new JdbcUserRepository(scopedJdbc),
              new JdbcWorkspaceRepository(scopedJdbc),
              new JdbcMembershipRepository(scopedJdbc),
              new JdbcProjectRepository(scopedJdbc),
              java.util.List.of(),
              new SpringPasswordHasher(passwordEncoder),
              new JdbcAuditAdapter(scopedJdbc, ids, Clock.systemUTC()),
              new SpringTransactionRunner(new DataSourceTransactionManager(scopedDataSource)),
              ids,
              Clock.systemUTC());
      var command =
          new IdentityBootstrapService.BootstrapCommand(
              "bootstrap@example.test",
              "secure-bootstrap-password",
              "Admin",
              "Workspace",
              "UTC",
              "USD");
      try (var executor = Executors.newFixedThreadPool(2)) {
        CountDownLatch start = new CountDownLatch(1);
        var first =
            executor.submit(() -> {
              start.await();
              return bootstrap.bootstrapIfNeeded(command);
            });
        var second =
            executor.submit(() -> {
              start.await();
              return bootstrap.bootstrapIfNeeded(command);
            });
        start.countDown();
        assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
            .containsExactlyInAnyOrder(true, false);
      }
      assertThat(scopedJdbc.sql("SELECT count(*) FROM users").query(Long.class).single())
          .isEqualTo(1);
      assertThat(scopedJdbc.sql("SELECT count(*) FROM workspaces").query(Long.class).single())
          .isEqualTo(1);
    } finally {
      jdbc.sql("DROP SCHEMA " + schema + " CASCADE").update();
    }
  }

  private String demoteAfter(CountDownLatch start, UUID workspaceId, UUID actor, String email)
      throws InterruptedException {
    start.await();
    try {
      workspaceService.upsertMember(workspaceId, actor, email, UserRole.MEMBER);
      return "OK";
    } catch (ApplicationException exception) {
      return exception.code();
    }
  }

  private String resetAfter(CountDownLatch start, String token, String password)
      throws InterruptedException {
    start.await();
    try {
      identityService.confirmPasswordReset(token, password);
      return "OK";
    } catch (ApplicationException exception) {
      return exception.code();
    }
  }

  private void awaitDatabaseLockCount(int expected) {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          Long waiting =
              jdbc.sql(
                      "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                          + " AND wait_event_type = 'Lock' AND (query LIKE '%users%' OR query LIKE '%email_tokens%')")
                  .query(Long.class)
                  .single();
          assertThat(waiting).isGreaterThanOrEqualTo(expected);
        });
  }
}
