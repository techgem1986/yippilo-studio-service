package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Provider deregistration semantics: cross-workspace safety guard, ADMIN-only enforcement, cascade
 * cleanup of credentials/models/routes, audit trail and the built-in catalog removal tombstone.
 */
@Tag("integration")
@Tag("phase-3")
class ProviderDeletionIT extends AbstractIntegrationTest {

  @Autowired private ProviderHubService hubService;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private ProviderRepository providerRepository;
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
  void providerDeletionIsGuardedByOtherWorkspacesAndSuppressesBuiltInSeeding() throws Throwable {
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

    Provider provider = providerRepository.findByCode("cloudflare_workers_ai").orElseThrow();
    assertThat(providerRepository.existsRemoval(workspaceA, "cloudflare_workers_ai")).isFalse();

    // A credential in another workspace blocks deletion from workspace A (safe failure).
    UUID credentialB =
        hubService
            .addCredential(
                adminUserId,
                workspaceB,
                new AddCredentialCommand(
                    provider.id(),
                    "delete-guard-" + UUID.randomUUID(),
                    BillingMode.BYOK,
                    "sk-test-provider-deletion-0001",
                    null))
            .credential()
            .id();
    ApplicationException inUse =
        expectError(
            () -> hubService.deleteProvider(adminUserId, workspaceA, provider.id()),
            "PROVIDER_IN_USE");
    assertThat(inUse.category()).isEqualTo(ErrorCategory.CONFLICT);
    assertThat(providerRepository.findById(provider.id())).isPresent();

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
            () -> hubService.deleteProvider(memberId, workspaceA, provider.id()),
            "ADMIN_ROLE_REQUIRED");
    assertThat(forbidden.category()).isEqualTo(ErrorCategory.FORBIDDEN);

    // Remove the other workspace's credential, add one in workspace A and a route to a provider
    // model; deletion then cascades credentials/models and clears the route in the active
    // workspace.
    hubService.deleteCredential(adminUserId, workspaceB, credentialB);
    hubService.addCredential(
        adminUserId,
        workspaceA,
        new AddCredentialCommand(
            provider.id(),
            "delete-a-" + UUID.randomUUID(),
            BillingMode.BYOK,
            "sk-test-provider-deletion-0002",
            null));
    UUID modelId = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO provider_models (id, provider_id, external_model_id, display_name,"
                + " model_type, capabilities, capabilities_source, pricing_metadata, enabled,"
                + " discovered_at, updated_at) VALUES (?, ?, '@cf/meta/llama-3.1-8b-instruct',"
                + " 'Llama 3.1 8B', 'TEXT', '[\"TEXT\"]'::jsonb, 'DISCOVERED', '{}'::jsonb, true,"
                + " now(), now())")
        .params(modelId, provider.id())
        .update();
    jdbc.sql(
            "INSERT INTO task_model_mappings (workspace_id, task, model_id, fallback_model_id,"
                + " timeout_seconds, max_retries, updated_at)"
                + " VALUES (?, 'TOPIC_IDEATION', ?, NULL, 30, 0, now())")
        .params(workspaceA, modelId)
        .update();

    hubService.deleteProvider(adminUserId, workspaceA, provider.id());

    assertThat(providerRepository.findById(provider.id())).isPresent();
    assertThat(providerRepository.existsRemoval(workspaceA, "cloudflare_workers_ai")).isTrue();
    assertThat(
            jdbc.sql("SELECT count(*) FROM provider_credentials WHERE provider_id = ?")
                .param(provider.id())
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM provider_models WHERE provider_id = ?")
                .param(provider.id())
                .query(Long.class)
                .single())
        .isGreaterThanOrEqualTo(1);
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
                .param(provider.id().toString())
                .query(Long.class)
                .single())
        .isEqualTo(1);

    // Startup seeding must not recreate a provider the user explicitly removed.
    assertThat(hubService.seedCatalog()).isZero();
    assertThat(providerRepository.findByCode("cloudflare_workers_ai")).isPresent();

    // Re-registering the built-in code restores it and clears the catalogue tombstone.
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
    assertThat(providerRepository.existsRemoval(workspaceA, "cloudflare_workers_ai")).isFalse();
    assertThat(providerRepository.findByCode("cloudflare_workers_ai")).isPresent();
  }
}
