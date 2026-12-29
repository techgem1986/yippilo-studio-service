package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.provider.ProviderCatalogSeeder;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.ProviderHubService.AddCredentialCommand;
import com.yippilo.studio.application.provider.ProviderHubService.RegisterProviderCommand;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Provider deregistration semantics inside a workspace-owned registry (FR-WS-004): ADMIN-only
 * enforcement, cascade cleanup of that workspace's credentials/models/routes, audit trail, the
 * per-workspace removal tombstone and complete isolation from another workspace's registry.
 */
@Tag("integration")
@Tag("phase-3")
class ProviderDeletionIT extends AbstractIntegrationTest {

  @Autowired private ProviderHubService hubService;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private ProviderRepository providerRepository;
  @Autowired private ProviderCatalogSeeder catalogSeeder;
  @Autowired private JdbcClient jdbc;

  @FunctionalInterface
  private interface ThrowingCallable {
    void call() throws Exception;
  }

  private static ApplicationException expectError(ThrowingCallable callable, String code)
      throws Throwable {
    try {
      callable.call();
      throw new AssertionError("Expected ApplicationException with code " + code);
    } catch (ApplicationException exception) {
      assertThat(exception.code()).isEqualTo(code);
      return exception;
    }
  }

  @Test
  void providerDeletionOnlyTouchesTheOwningWorkspaceAndSuppressesBuiltInSeeding() throws Throwable {
    UUID adminUserId =
        jdbc.sql("SELECT id FROM users WHERE email = 'admin@yippilo.local'")
            .query(UUID.class)
            .single();
    UUID workspaceA =
        workspaceService
            .create(adminUserId, "Delete A " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD")
            .id();
    UUID workspaceB =
        workspaceService
            .create(adminUserId, "Delete B " + UUID.randomUUID(), WorkspaceType.LOCAL, "UTC", "USD")
            .id();

    // Each workspace owns its own copy of the built-in catalog (FR-WS-004).
    Provider providerA =
        providerRepository.findByCode(workspaceA, "cloudflare_workers_ai").orElseThrow();
    Provider providerB =
        providerRepository.findByCode(workspaceB, "cloudflare_workers_ai").orElseThrow();
    assertThat(providerA.workspaceId()).isEqualTo(workspaceA);
    assertThat(providerB.id()).isNotEqualTo(providerA.id());
    assertThat(providerRepository.existsRemoval(workspaceA, "cloudflare_workers_ai")).isFalse();

    // Another workspace's credential (and model) must never block or leak into this workspace.
    hubService.addCredential(
        adminUserId,
        workspaceB,
        new AddCredentialCommand(
            providerB.id(),
            "delete-guard-" + UUID.randomUUID(),
            BillingMode.BYOK,
            "sk-test-provider-deletion-0001",
            null));
    UUID modelB = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO provider_models (id, workspace_id, provider_id, external_model_id,"
                + " display_name, model_type, capabilities, capabilities_source, pricing_metadata,"
                + " enabled, discovered_at, updated_at) VALUES (?, ?, ?,"
                + " '@cf/meta/llama-3.1-8b-instruct', 'Llama B', 'TEXT', '[\"TEXT\"]'::jsonb,"
                + " 'DISCOVERED', '{}'::jsonb, true, now(), now())")
        .params(modelB, workspaceB, providerB.id())
        .update();

    // A workspace MEMBER cannot delete a provider.
    UUID memberId = UUID.randomUUID();
    String memberEmail = "delete-member-" + UUID.randomUUID() + "@yippilo.local";
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, role, status,"
                + " email_verified, preferences, failed_login_attempts, created_at, updated_at)"
                + " VALUES (?, ?, 'not-a-real-hash', 'Delete Member', 'MEMBER', 'ACTIVE', true,"
                + " '{}'::jsonb, 0, ?, ?)")
        .params(memberId, memberEmail, now, now)
        .update();
    workspaceService.upsertMember(workspaceA, adminUserId, memberEmail, UserRole.MEMBER);
    ApplicationException forbidden =
        expectError(
            () -> hubService.deleteProvider(memberId, workspaceA, providerA.id()),
            "ADMIN_ROLE_REQUIRED");
    assertThat(forbidden.category()).isEqualTo(ErrorCategory.FORBIDDEN);

    // A provider id from another workspace is simply not found here.
    ApplicationException foreign =
        expectError(
            () -> hubService.deleteProvider(adminUserId, workspaceA, providerB.id()),
            "PROVIDER_NOT_FOUND");
    assertThat(foreign.category()).isEqualTo(ErrorCategory.NOT_FOUND);

    // Credential, model and route in workspace A; deletion cascades them and clears the route.
    hubService.addCredential(
        adminUserId,
        workspaceA,
        new AddCredentialCommand(
            providerA.id(),
            "delete-a-" + UUID.randomUUID(),
            BillingMode.BYOK,
            "sk-test-provider-deletion-0002",
            null));
    UUID modelA = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO provider_models (id, workspace_id, provider_id, external_model_id,"
                + " display_name, model_type, capabilities, capabilities_source, pricing_metadata,"
                + " enabled, discovered_at, updated_at) VALUES (?, ?, ?,"
                + " '@cf/meta/llama-3.1-8b-instruct', 'Llama A', 'TEXT', '[\"TEXT\"]'::jsonb,"
                + " 'DISCOVERED', '{}'::jsonb, true, now(), now())")
        .params(modelA, workspaceA, providerA.id())
        .update();
    jdbc.sql(
            "INSERT INTO task_model_mappings (workspace_id, task, model_id, fallback_model_id,"
                + " timeout_seconds, max_retries, updated_at)"
                + " VALUES (?, 'TOPIC_IDEATION', ?, NULL, 30, 0, now())")
        .params(workspaceA, modelA)
        .update();

    hubService.deleteProvider(adminUserId, workspaceA, providerA.id());

    assertThat(providerRepository.findById(workspaceA, providerA.id())).isEmpty();
    assertThat(providerRepository.existsRemoval(workspaceA, "cloudflare_workers_ai")).isTrue();
    assertThat(
            jdbc.sql("SELECT count(*) FROM provider_credentials WHERE provider_id = ?")
                .param(providerA.id())
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM provider_models WHERE provider_id = ?")
                .param(providerA.id())
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            jdbc.sql(
                    "SELECT model_id FROM task_model_mappings"
                        + " WHERE workspace_id = ? AND task = 'TOPIC_IDEATION'")
                .param(workspaceA)
                .query()
                .singleRow()
                .get("model_id"))
        .isNull();
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM audit_logs"
                        + " WHERE action = 'PROVIDER_DELETED' AND entity_id = ?")
                .param(providerA.id().toString())
                .query(Long.class)
                .single())
        .isEqualTo(1);

    // Workspace B keeps its own provider, credential and model untouched.
    assertThat(providerRepository.findById(workspaceB, providerB.id())).isPresent();
    assertThat(
            jdbc.sql("SELECT count(*) FROM provider_credentials WHERE provider_id = ?")
                .param(providerB.id())
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT count(*) FROM provider_models WHERE provider_id = ?")
                .param(providerB.id())
                .query(Long.class)
                .single())
        .isEqualTo(1);

    // Seeding tops up other workspaces but never recreates a provider this workspace removed.
    assertThat(catalogSeeder.seedForWorkspace(workspaceA)).isZero();
    assertThat(providerRepository.findByCode(workspaceA, "cloudflare_workers_ai")).isEmpty();
    assertThat(providerRepository.findByCode(workspaceB, "cloudflare_workers_ai")).isPresent();

    // Re-registering the built-in code restores it and clears the removal tombstone.
    Provider restored =
        hubService.registerProvider(
            adminUserId,
            workspaceA,
            new RegisterProviderCommand(
                "cloudflare_workers_ai",
                "Cloudflare Workers AI",
                "Cloudflare",
                "https://api.cloudflare.com/client/v4/accounts/YOUR_ACCOUNT_ID/ai",
                "API_KEY",
                List.of("TEXT", "IMAGE")));
    assertThat(restored.providerCode()).isEqualTo("cloudflare_workers_ai");
    assertThat(restored.workspaceId()).isEqualTo(workspaceA);
    assertThat(providerRepository.existsRemoval(workspaceA, "cloudflare_workers_ai")).isFalse();
    assertThat(providerRepository.findByCode(workspaceA, "cloudflare_workers_ai")).isPresent();
  }
}
