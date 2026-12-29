package com.yippilo.studio.boot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.yippilo.studio.application.provider.BudgetService;
import com.yippilo.studio.application.provider.ModelRoutingService;
import com.yippilo.studio.application.provider.ModelRoutingService.TaskMappingCommand;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.ProviderHubService.AddCredentialCommand;
import com.yippilo.studio.application.provider.ProviderHubService.RegisterProviderCommand;
import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.provider.ProviderInvocationService.TextGenerationCommand;
import com.yippilo.studio.application.provider.ProviderInvocationService.TextInvocationOutcome;
import com.yippilo.studio.application.provider.UsageQueryService;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.BudgetPeriod;
import com.yippilo.studio.domain.provider.BudgetScope;
import com.yippilo.studio.domain.provider.CostType;
import com.yippilo.studio.domain.provider.DiscoverySource;
import com.yippilo.studio.domain.provider.Provider;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Phase 3 gate: routing, bounded retries, explicit fallback, token ceilings, spend admission,
 * idempotency and usage recording against PostgreSQL and a WireMock provider (no paid calls).
 */
@Tag("integration")
@Tag("phase-3")
class ProviderAdmissionIT extends AbstractIntegrationTest {

  private static final String RAW_API_KEY = "sk-live-admission-secret-12345678";
  private static final String CHAT_OK =
      "{\"id\":\"chatcmpl-1\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Hello"
          + " from the stub\"}}],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5}}";
  private static final String FALLBACK_CHAT_OK =
      "{\"id\":\"chatcmpl-2\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Fallback"
          + " answer\"}}],\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":4}}";
  private static final String MODELS_JSON =
      "{\"object\":\"list\",\"data\":[{\"id\":\"gpt-4o-mini\"},{\"id\":\"dall-e-3\"}]}";
  private static final String PRICING_JSON =
      "{\"inputPer1k\":1.0,\"outputPer1k\":2.0,\"currency\":\"USD\"}";

  private static WireMockServer wireMock;

  @Autowired private ProviderHubService hubService;
  @Autowired private ModelRoutingService routingService;
  @Autowired private ProviderInvocationService invocationService;
  @Autowired private BudgetService budgetService;
  @Autowired private UsageQueryService usageQueryService;
  @Autowired private ProviderRepository providerRepository;
  @Autowired private WorkspaceService workspaceService;
  @Autowired private JdbcClient jdbc;

  private UUID adminUserId;
  private UUID workspaceId;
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
    workspaceId =
        jdbc.sql(
                "SELECT workspace_id FROM workspace_members WHERE user_id = ?"
                    + " ORDER BY created_at LIMIT 1")
            .param(adminUserId)
            .query(UUID.class)
            .single();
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
                            "WireMock OpenAI-compatible",
                            "Test",
                            base,
                            "API_KEY",
                            List.of("TEXT", "IMAGE")))
                    .id());
    hubService.updateProvider(adminUserId, workspaceId, providerId, base, true);
  }

  private void stubModelsOk() {
    wireMock.stubFor(
        get(urlPathEqualTo("/v1/models"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(MODELS_JSON)));
  }

  private void stubChatOk() {
    wireMock.stubFor(
        post(urlPathEqualTo("/v1/chat/completions"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(CHAT_OK)));
  }

  private record RouteSetup(UUID credentialId, UUID textModelId, UUID fallbackModelId) {}

  private RouteSetup prepareRoute(boolean withFallback, int maxRetries) {
    UUID credentialId =
        hubService
            .addCredential(
                adminUserId,
                workspaceId,
                new AddCredentialCommand(
                    providerId,
                    "admission-" + UUID.randomUUID(),
                    BillingMode.BYOK,
                    RAW_API_KEY,
                    null))
            .credential()
            .id();
    hubService.validateCredential(adminUserId, workspaceId, credentialId);
    var discovery = hubService.discoverModels(adminUserId, workspaceId, providerId);
    assertThat(discovery.source()).isEqualTo(DiscoverySource.REMOTE_API);
    UUID textModelId = null;
    for (var model : discovery.models()) {
      if ("gpt-4o-mini".equals(model.externalModelId())) {
        textModelId = model.id();
      }
    }
    assertThat(textModelId).isNotNull();
    jdbc.sql(
            "UPDATE provider_models SET pricing_metadata = ?::jsonb"
                + " WHERE provider_id = ? AND external_model_id = 'gpt-4o-mini'")
        .params(PRICING_JSON, providerId)
        .update();
    jdbc.sql(
            "INSERT INTO provider_models (id, workspace_id, provider_id, external_model_id,"
                + " display_name,"
                + " model_type, capabilities, capabilities_source, pricing_metadata, enabled,"
                + " discovered_at, updated_at) VALUES (?, ?, ?, 'gpt-4o-fallback',"
                + " 'GPT-4o Fallback', 'TEXT', '[\"TEXT\"]'::jsonb, 'DISCOVERED', ?::jsonb, true,"
                + " now(), now())"
                + " ON CONFLICT (workspace_id, provider_id, external_model_id) DO UPDATE SET"
                + " pricing_metadata = EXCLUDED.pricing_metadata, enabled = true")
        .params(UUID.randomUUID(), workspaceId, providerId, PRICING_JSON)
        .update();
    UUID fallbackModelId =
        jdbc.sql(
                "SELECT id FROM provider_models WHERE workspace_id = ? AND provider_id = ?"
                    + " AND external_model_id = 'gpt-4o-fallback'")
            .params(workspaceId, providerId)
            .query(UUID.class)
            .single();
    routingService.updateMapping(
        adminUserId,
        workspaceId,
        new TaskMappingCommand(
            "TOPIC_IDEATION", textModelId, withFallback ? fallbackModelId : null, 10, maxRetries));
    return new RouteSetup(credentialId, textModelId, fallbackModelId);
  }

  private TextGenerationCommand command(String key, Integer maxOutputTokens, String prompt) {
    return new TextGenerationCommand(
        workspaceId,
        adminUserId,
        com.yippilo.studio.domain.provider.TaskType.TOPIC_IDEATION,
        null,
        prompt,
        maxOutputTokens,
        key,
        null,
        "req-" + key);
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

  @FunctionalInterface
  private interface ThrowingCallable {
    void call() throws Exception;
  }

  @Test
  void budgetAdmissionIdempotencyAndUsageCaptureProtectPaidCalls() throws Throwable {
    RouteSetup setup = prepareRoute(false, 0);
    stubChatOk();
    hubService.setCredentialBudget(
        adminUserId,
        workspaceId,
        setup.credentialId(),
        BudgetScope.CREDENTIAL,
        null,
        BudgetPeriod.MONTHLY,
        new BigDecimal("0.01"),
        "USD");

    String rejectedKey = "budget-reject-" + UUID.randomUUID();
    ApplicationException exhausted =
        expectError(
            () -> invocationService.generateText(command(rejectedKey, 100, "Say hello")),
            "BUDGET_EXHAUSTED");
    assertThat(exhausted.category()).isEqualTo(ErrorCategory.BUDGET_EXHAUSTED);
    assertThat(wireMock.findAll(postRequestedFor(urlPathEqualTo("/v1/chat/completions"))))
        .isEmpty();
    assertThat(
            jdbc.sql("SELECT count(*) FROM generation_usage WHERE idempotency_key = ?")
                .param(rejectedKey)
                .query(Long.class)
                .single())
        .isZero();

    hubService.setCredentialBudget(
        adminUserId,
        workspaceId,
        setup.credentialId(),
        BudgetScope.CREDENTIAL,
        null,
        BudgetPeriod.MONTHLY,
        new BigDecimal("1.00"),
        "USD");
    String key = "admit-" + UUID.randomUUID();
    TextInvocationOutcome outcome = invocationService.generateText(command(key, 100, "Say hello"));
    assertThat(outcome.fallbackUsed()).isFalse();
    assertThat(outcome.modelId()).isEqualTo(setup.textModelId());
    assertThat(outcome.providerId()).isEqualTo(providerId);
    assertThat(outcome.costType()).isEqualTo(CostType.ESTIMATED);
    assertThat(outcome.cost()).isEqualByComparingTo(new BigDecimal("0.022000"));
    assertThat(outcome.result().text()).isEqualTo("Hello from the stub");
    wireMock.verify(1, postRequestedFor(urlPathEqualTo("/v1/chat/completions")));

    var usageRow =
        jdbc.sql(
                "SELECT status, input_tokens, output_tokens, cost_type, estimated_cost,"
                    + " actual_cost, usage_source, billing_mode FROM generation_usage"
                    + " WHERE idempotency_key = ?")
            .param(key)
            .query()
            .singleRow();
    assertThat(usageRow.get("status")).isEqualTo("SUCCEEDED");
    assertThat(usageRow.get("input_tokens")).isEqualTo(12);
    assertThat(usageRow.get("output_tokens")).isEqualTo(5);
    assertThat(usageRow.get("cost_type")).isEqualTo("ESTIMATED");
    assertThat((BigDecimal) usageRow.get("estimated_cost")).isEqualByComparingTo("0.022000");
    assertThat(usageRow.get("actual_cost")).isNull();
    assertThat(usageRow.get("usage_source")).isEqualTo("PROVIDER_REPORTED");
    assertThat(usageRow.get("billing_mode")).isEqualTo("BYOK");

    var reservationRow =
        jdbc.sql("SELECT state, settled_amount FROM spend_reservations WHERE idempotency_key = ?")
            .param(key)
            .query()
            .singleRow();
    assertThat(reservationRow.get("state")).isEqualTo("DEBITED");
    assertThat((BigDecimal) reservationRow.get("settled_amount")).isEqualByComparingTo("0.022000");

    var summary =
        usageQueryService.summary(
            adminUserId, workspaceId, LocalDate.now(ZoneOffset.UTC), LocalDate.now(ZoneOffset.UTC));
    assertThat(summary.requests()).isGreaterThanOrEqualTo(1);
    assertThat(summary.inputTokens()).isGreaterThanOrEqualTo(12);
    assertThat(summary.outputTokens()).isGreaterThanOrEqualTo(5);
    assertThat(summary.estimatedCostUsd()).isGreaterThanOrEqualTo(new BigDecimal("0.022"));

    expectError(
        () -> invocationService.generateText(command(key, 100, "Say hello")),
        "IDEMPOTENCY_KEY_ALREADY_COMPLETED");
    wireMock.verify(1, postRequestedFor(urlPathEqualTo("/v1/chat/completions")));
    assertThat(
            jdbc.sql("SELECT count(*) FROM generation_usage WHERE idempotency_key = ?")
                .param(key)
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void retriesAreBoundedAndChargeExactlyOnce() throws Throwable {
    prepareRoute(false, 1);
    wireMock.stubFor(
        post(urlPathEqualTo("/v1/chat/completions"))
            .inScenario("retry")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(aResponse().withStatus(503))
            .willSetStateTo("ok"));
    wireMock.stubFor(
        post(urlPathEqualTo("/v1/chat/completions"))
            .inScenario("retry")
            .whenScenarioStateIs("ok")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(CHAT_OK)));
    String key = "retry-" + UUID.randomUUID();
    TextInvocationOutcome outcome = invocationService.generateText(command(key, 100, "Say hello"));
    assertThat(outcome.result().text()).isEqualTo("Hello from the stub");
    wireMock.verify(2, postRequestedFor(urlPathEqualTo("/v1/chat/completions")));
    assertThat(
            jdbc.sql("SELECT count(*) FROM generation_usage WHERE idempotency_key = ?")
                .param(key)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM spend_reservations WHERE idempotency_key = ?"
                        + " AND state = 'DEBITED'")
                .param(key)
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void fallbackIsUsedOnlyWhenExplicitlyConfigured() throws Throwable {
    RouteSetup setup = prepareRoute(false, 0);
    wireMock.stubFor(
        post(urlPathEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(503)));
    String primaryOnlyKey = "primary-only-" + UUID.randomUUID();
    ApplicationException unavailable =
        expectError(
            () -> invocationService.generateText(command(primaryOnlyKey, 100, "Say hello")),
            "PROVIDER_UNAVAILABLE");
    assertThat(unavailable.category()).isEqualTo(ErrorCategory.PROVIDER_UNAVAILABLE);
    wireMock.verify(1, postRequestedFor(urlPathEqualTo("/v1/chat/completions")));

    wireMock.resetAll();
    wireMock.stubFor(
        post(urlPathEqualTo("/v1/chat/completions"))
            .withRequestBody(containing("gpt-4o-mini"))
            .willReturn(aResponse().withStatus(503)));
    wireMock.stubFor(
        post(urlPathEqualTo("/v1/chat/completions"))
            .withRequestBody(containing("gpt-4o-fallback"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(FALLBACK_CHAT_OK)));
    routingService.updateMapping(
        adminUserId,
        workspaceId,
        new TaskMappingCommand(
            "TOPIC_IDEATION", setup.textModelId(), setup.fallbackModelId(), 10, 0));

    String key = "fallback-" + UUID.randomUUID();
    TextInvocationOutcome outcome = invocationService.generateText(command(key, 100, "Say hello"));
    assertThat(outcome.fallbackUsed()).isTrue();
    assertThat(outcome.modelId()).isEqualTo(setup.fallbackModelId());
    assertThat(outcome.result().text()).isEqualTo("Fallback answer");
    wireMock.verify(
        1,
        postRequestedFor(urlPathEqualTo("/v1/chat/completions"))
            .withRequestBody(containing("gpt-4o-mini")));
    wireMock.verify(
        1,
        postRequestedFor(urlPathEqualTo("/v1/chat/completions"))
            .withRequestBody(containing("gpt-4o-fallback")));

    assertThat(
            jdbc.sql("SELECT state FROM spend_reservations WHERE idempotency_key = ?")
                .param(key)
                .query(String.class)
                .single())
        .isEqualTo("RELEASED");
    assertThat(
            jdbc.sql("SELECT state FROM spend_reservations WHERE idempotency_key = ?")
                .param(key + ":fallback")
                .query(String.class)
                .single())
        .isEqualTo("DEBITED");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM generation_usage WHERE idempotency_key = ?"
                        + " AND status = 'FAILED' AND failure_class = 'UNAVAILABLE'")
                .param(key)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM generation_usage WHERE idempotency_key = ?"
                        + " AND status = 'SUCCEEDED'")
                .param(key + ":fallback")
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void managedCredentialsAreBlockedWhileTheGatewayIsNotConfigured() throws Throwable {
    // Use a dedicated workspace so the earlier BYOK credential of the shared workspace cannot be
    // selected for the same provider (BYOK is preferred over MANAGED when both exist).
    UUID managedWorkspaceId =
        workspaceService
            .create(
                adminUserId,
                "Managed " + UUID.randomUUID(),
                com.yippilo.studio.domain.workspace.WorkspaceType.LOCAL,
                "UTC",
                "USD")
            .id();
    // Provider rows and models are workspace-owned (FR-WS-004): the managed workspace registers
    // its own OpenAI-compatible endpoint instead of reusing another workspace's provider id.
    UUID managedProviderId =
        hubService
            .registerProvider(
                adminUserId,
                managedWorkspaceId,
                new RegisterProviderCommand(
                    "openai_compatible",
                    "WireMock OpenAI-compatible",
                    "Test",
                    "http://127.0.0.1:" + wireMock.port() + "/v1",
                    "API_KEY",
                    List.of("TEXT", "IMAGE")))
            .id();
    UUID managedCredentialId =
        hubService
            .addCredential(
                adminUserId,
                managedWorkspaceId,
                new AddCredentialCommand(
                    managedProviderId,
                    "managed-" + UUID.randomUUID(),
                    BillingMode.MANAGED,
                    RAW_API_KEY,
                    null))
            .credential()
            .id();
    hubService.validateCredential(adminUserId, managedWorkspaceId, managedCredentialId);
    var discovery = hubService.discoverModels(adminUserId, managedWorkspaceId, managedProviderId);
    UUID textModelId =
        discovery.models().stream()
            .filter(model -> "gpt-4o-mini".equals(model.externalModelId()))
            .findFirst()
            .orElseThrow()
            .id();
    jdbc.sql(
            "UPDATE provider_models SET pricing_metadata = ?::jsonb"
                + " WHERE workspace_id = ? AND provider_id = ?"
                + " AND external_model_id = 'gpt-4o-mini'")
        .params(PRICING_JSON, managedWorkspaceId, managedProviderId)
        .update();
    routingService.updateMapping(
        adminUserId,
        managedWorkspaceId,
        new TaskMappingCommand("TOPIC_IDEATION", textModelId, null, 10, 0));
    stubChatOk();
    String key = "managed-" + UUID.randomUUID();
    ApplicationException blocked =
        expectError(
            () ->
                invocationService.generateText(
                    new TextGenerationCommand(
                        managedWorkspaceId,
                        adminUserId,
                        com.yippilo.studio.domain.provider.TaskType.TOPIC_IDEATION,
                        null,
                        "Say hello",
                        100,
                        key,
                        null,
                        "req-" + key)),
            "MANAGED_BILLING_UNAVAILABLE");
    assertThat(blocked.category()).isEqualTo(ErrorCategory.SERVICE_UNAVAILABLE);
    assertThat(wireMock.findAll(postRequestedFor(urlPathEqualTo("/v1/chat/completions"))))
        .isEmpty();
  }

  @Test
  void tokenCeilingsAndMissingRoutingFailBeforeCallingProviders() throws Throwable {
    prepareRoute(false, 0);
    stubChatOk();
    expectError(
        () ->
            invocationService.generateText(command("out-" + UUID.randomUUID(), 5000, "Say hello")),
        "OUTPUT_TOKEN_CEILING_EXCEEDED");
    expectError(
        () ->
            invocationService.generateText(
                command("in-" + UUID.randomUUID(), 100, "a".repeat(40000))),
        "INPUT_TOKEN_CEILING_EXCEEDED");
    routingService.updateMapping(
        adminUserId, workspaceId, new TaskMappingCommand("TOPIC_IDEATION", null, null, 10, 0));
    ApplicationException missing =
        expectError(
            () ->
                invocationService.generateText(
                    command("none-" + UUID.randomUUID(), 100, "Say hello")),
            "TASK_MODEL_NOT_CONFIGURED");
    assertThat(missing.category()).isEqualTo(ErrorCategory.CONFLICT);
    assertThat(wireMock.findAll(postRequestedFor(urlPathEqualTo("/v1/chat/completions"))))
        .isEmpty();
  }

  @Test
  void validatedByokCredentialIsPreferredOverManagedWhenBothExist() throws Throwable {
    // A MANAGED credential (needs the hosted gateway) and a BYOK credential on the same provider:
    // selection must pick BYOK so generation succeeds without the managed gateway.
    hubService.addCredential(
        adminUserId,
        workspaceId,
        new AddCredentialCommand(
            providerId,
            "managed-mixed-" + UUID.randomUUID(),
            BillingMode.MANAGED,
            RAW_API_KEY,
            null));
    RouteSetup setup = prepareRoute(false, 0);
    stubChatOk();
    String key = "mixed-" + UUID.randomUUID();
    TextInvocationOutcome outcome = invocationService.generateText(command(key, 100, "Say hello"));
    assertThat(outcome.result().text()).isEqualTo("Hello from the stub");
    assertThat(outcome.reservationId()).isNotNull();
    var mode =
        jdbc.sql(
                "SELECT c.billing_mode FROM spend_reservations r"
                    + " JOIN provider_credentials c ON c.id = r.credential_id"
                    + " WHERE r.id = ?")
            .param(outcome.reservationId())
            .query(String.class)
            .single();
    assertThat(mode).isEqualTo("BYOK");
    assertThat(setup.credentialId()).isNotNull();
  }
}
