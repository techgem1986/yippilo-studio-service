package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderAdapterRegistry;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.TextGenerationProvider;
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.EndpointGuard;
import com.yippilo.studio.application.provider.port.ManagedBillingGateway;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SecretCipherUnavailableException;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.CostCalculator;
import com.yippilo.studio.domain.provider.CostType;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.provider.ProviderCredential;
import com.yippilo.studio.domain.provider.ProviderModel;
import com.yippilo.studio.domain.provider.ReservationState;
import com.yippilo.studio.domain.provider.TaskMapping;
import com.yippilo.studio.domain.provider.TaskType;
import com.yippilo.studio.domain.provider.UsageSource;
import com.yippilo.studio.domain.provider.ValidationStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Executes text generation through the configured task route with bounded retries, explicit
 * fallback, pre-call spend admission and usage reconciliation (FR-AI-007..012, FR-BILL-004..008).
 * The same {@link ProviderAdmissionService} gate is reused by Phase 4/5 content and media use cases
 * so no paid call can bypass ceilings or budgets.
 */
public final class ProviderInvocationService {

  /** Command for a text generation call routed through the task mappings. */
  public record TextGenerationCommand(
      UUID workspaceId,
      UUID actorUserId,
      TaskType task,
      String systemPrompt,
      String prompt,
      Integer maxOutputTokens,
      String idempotencyKey,
      UUID seriesId,
      String requestId) {}

  /** Result plus routing/cost metadata for callers and audit trails. */
  public record TextInvocationOutcome(
      TextGenerationProvider.TextGenerationResult result,
      UUID providerId,
      UUID modelId,
      boolean fallbackUsed,
      CostType costType,
      BigDecimal cost,
      String currency,
      UUID reservationId) {}

  private record CallContext(
      Provider provider,
      ProviderModel model,
      ProviderCredential credential,
      TaskMapping mapping,
      TextGenerationCommand command,
      int maxOutputTokens,
      String idempotencyKey) {}

  private final ModelRoutingService routingService;
  private final CredentialRepository credentialRepository;
  private final SecretCipher secretCipher;
  private final EndpointGuard endpointGuard;
  private final ProviderAdapterRegistry adapterRegistry;
  private final ProviderAdmissionService admissionService;
  private final ManagedBillingGateway managedBillingGateway;
  private final ProviderLimits limits;
  private final IdGenerator idGenerator;

  public ProviderInvocationService(
      ModelRoutingService routingService,
      CredentialRepository credentialRepository,
      SecretCipher secretCipher,
      EndpointGuard endpointGuard,
      ProviderAdapterRegistry adapterRegistry,
      ProviderAdmissionService admissionService,
      ManagedBillingGateway managedBillingGateway,
      ProviderLimits limits,
      IdGenerator idGenerator,
      Clock clock) {
    this.routingService = routingService;
    this.credentialRepository = credentialRepository;
    this.secretCipher = secretCipher;
    this.endpointGuard = endpointGuard;
    this.adapterRegistry = adapterRegistry;
    this.admissionService = admissionService;
    this.managedBillingGateway = managedBillingGateway;
    this.limits = limits;
    this.idGenerator = idGenerator;
  }

  public TextInvocationOutcome generateText(TextGenerationCommand command) {
    if (command.task() == null || command.task().requiredCapability() != Capability.TEXT) {
      throw ApplicationException.validation(
          "TASK_NOT_TEXT", "generateText only accepts text-capable tasks.");
    }
    if (command.prompt() == null || command.prompt().isBlank()) {
      throw ApplicationException.validation("INVALID_PROMPT", "Prompt must not be blank.");
    }
    ModelRoutingService.ResolvedRoute route =
        routingService.resolve(command.workspaceId(), command.task());
    try {
      return invokeTarget(route.mapping(), route.primary(), command, false);
    } catch (ApplicationException primaryFailure) {
      if (route.fallback() == null || !ProviderErrors.isFallbackEligible(primaryFailure)) {
        throw primaryFailure;
      }
      try {
        return invokeTarget(route.mapping(), route.fallback(), command, true);
      } catch (ApplicationException fallbackFailure) {
        fallbackFailure.addSuppressed(primaryFailure);
        throw fallbackFailure;
      }
    }
  }

  private TextInvocationOutcome invokeTarget(
      TaskMapping mapping,
      ModelRoutingService.RouteTarget target,
      TextGenerationCommand command,
      boolean fallbackUsed) {
    Provider provider = target.provider();
    ProviderModel model = target.model();
    if (!provider.enabled()) {
      throw ApplicationException.conflict(
          "PROVIDER_DISABLED", "Provider " + provider.providerName() + " is disabled.");
    }
    if (!model.enabled()) {
      throw ApplicationException.conflict(
          "MODEL_DISABLED", "Model " + model.externalModelId() + " is disabled.");
    }
    if (!model.supports(command.task().requiredCapability())) {
      throw ApplicationException.validation(
          "MODEL_CAPABILITY_MISMATCH",
          "Model " + model.externalModelId() + " does not support the task capability.");
    }
    ProviderAdapter adapter =
        adapterRegistry
            .find(provider.providerCode())
            .orElseThrow(() ->
                ApplicationException.providerUnavailable(
                    "PROVIDER_ADAPTER_NOT_FOUND",
                    "No adapter is registered for provider code " + provider.providerCode() + "."));
    if (!(adapter instanceof TextGenerationProvider textProvider)) {
      throw ApplicationException.validation(
          "CAPABILITY_NOT_SUPPORTED",
          "Provider " + provider.providerName() + " does not implement text generation.");
    }
    ProviderCredential credential = pickCredential(command.workspaceId(), provider.id());
    if (credential.validationStatus() == ValidationStatus.INVALID) {
      throw ApplicationException.conflict(
          "CREDENTIAL_INVALID",
          "The credential for "
              + provider.providerName()
              + " was rejected by the provider; validate or replace it.");
    }
    int maxOutputTokens =
        command.maxOutputTokens() == null
            ? (int) Math.min(limits.maxOutputTokens(), 1024L)
            : command.maxOutputTokens();
    if (maxOutputTokens < 1 || maxOutputTokens > limits.maxOutputTokens()) {
      throw ApplicationException.validation(
          "OUTPUT_TOKEN_CEILING_EXCEEDED",
          "Requested output tokens must be between 1 and " + limits.maxOutputTokens() + ".");
    }
    long inputEstimate = estimateInputTokens(command);
    Optional<BigDecimal> priced =
        CostCalculator.estimateText(model.pricing(), inputEstimate, maxOutputTokens);
    boolean costKnown = priced.isPresent();
    BigDecimal estimated = normalize(priced.orElse(BigDecimal.ZERO));
    String currency = CostCalculator.currencyOf(model.pricing());
    String baseKey =
        command.idempotencyKey() == null || command.idempotencyKey().isBlank()
            ? "gen-" + idGenerator.nextId()
            : command.idempotencyKey().trim();
    String idempotencyKey = fallbackUsed ? baseKey + ":fallback" : baseKey;
    if (idempotencyKey.length() > 200) {
      throw ApplicationException.validation(
          "INVALID_IDEMPOTENCY_KEY", "Idempotency key must be at most 200 characters.");
    }

    ProviderAdmissionService.AdmissionResult admission =
        admissionService.admit(
            new ProviderAdmissionService.AdmissionRequest(
                command.workspaceId(),
                credential.id(),
                provider.id(),
                model.id(),
                command.seriesId(),
                command.task(),
                credential.billingMode(),
                currency,
                inputEstimate,
                maxOutputTokens,
                estimated,
                costKnown,
                idempotencyKey));
    if (admission.state() == ReservationState.DEBITED) {
      throw ApplicationException.conflict(
          "IDEMPOTENCY_KEY_ALREADY_COMPLETED",
          "This idempotency key already completed. Reuse the stored result instead of calling the provider again.");
    }
    return executeAdmitted(
        admission.reservationId(),
        textProvider,
        provider,
        model,
        credential,
        mapping,
        command,
        maxOutputTokens,
        idempotencyKey,
        inputEstimate,
        estimated,
        currency,
        fallbackUsed);
  }

  private TextInvocationOutcome executeAdmitted(
      UUID reservationId,
      TextGenerationProvider textProvider,
      Provider provider,
      ProviderModel model,
      ProviderCredential credential,
      TaskMapping mapping,
      TextGenerationCommand command,
      int maxOutputTokens,
      String idempotencyKey,
      long inputEstimate,
      BigDecimal estimated,
      String currency,
      boolean fallbackUsed) {
    CallContext context =
        new CallContext(
            provider, model, credential, mapping, command, maxOutputTokens, idempotencyKey);
    TextGenerationProvider.TextGenerationResult result;
    try {
      result = callWithRetries(textProvider, context);
    } catch (ProviderCallException exception) {
      admissionService.release(reservationId, exception.failureType().name());
      throw ProviderErrors.toApplicationException(exception);
    } catch (ManagedBillingGateway.ManagedGatewayException exception) {
      admissionService.release(reservationId, exception.failureType().name());
      throw ProviderErrors.toApplicationException(
          new ProviderCallException(
              exception.failureType(), exception.retryable(), exception.getMessage()));
    } catch (ApplicationException exception) {
      admissionService.release(reservationId, exception.code());
      throw exception;
    }
    TokenUsage usage = result.usage();
    int inputTokens =
        usage != null && usage.inputTokens() != null
            ? usage.inputTokens()
            : (int) Math.min(Integer.MAX_VALUE, inputEstimate);
    int outputTokens =
        usage != null && usage.outputTokens() != null
            ? usage.outputTokens()
            : estimateOutputTokens(result.text());
    UsageSource usageSource =
        usage != null
                && usage.source() == UsageSource.PROVIDER_REPORTED
                && usage.inputTokens() != null
                && usage.outputTokens() != null
            ? UsageSource.PROVIDER_REPORTED
            : UsageSource.ESTIMATED;
    BigDecimal estimatedFinal =
        CostCalculator.estimateText(model.pricing(), inputTokens, outputTokens)
            .map(ProviderInvocationService::normalize)
            .orElse(estimated);
    CostType costType;
    BigDecimal actualCost = null;
    BigDecimal settledCost;
    if (result.reportedCostUsd() != null) {
      costType = CostType.ACTUAL;
      actualCost = normalize(result.reportedCostUsd());
      settledCost = actualCost;
    } else {
      costType = CostType.ESTIMATED;
      settledCost = estimatedFinal;
    }
    admissionService.settle(
        new ProviderAdmissionService.SettlementCommand(
            reservationId,
            inputTokens,
            outputTokens,
            null,
            null,
            estimatedFinal,
            actualCost,
            costType,
            usageSource));
    return new TextInvocationOutcome(
        result,
        provider.id(),
        model.id(),
        fallbackUsed,
        costType,
        settledCost,
        currency,
        reservationId);
  }

  private TextGenerationProvider.TextGenerationResult callWithRetries(
      TextGenerationProvider textProvider, CallContext context) {
    if (context.credential().billingMode() == BillingMode.MANAGED) {
      return callManaged(context);
    }
    String apiKey = decrypt(context.provider(), context.credential());
    endpointGuard.validateForCall(toUri(context.provider().baseUrl()));
    CredentialContext credentialContext =
        new CredentialContext(
            toUri(context.provider().baseUrl()), apiKey, context.mapping().timeoutSeconds());
    TextGenerationProvider.TextGenerationRequest request =
        new TextGenerationProvider.TextGenerationRequest(
            credentialContext,
            context.model().externalModelId(),
            context.command().systemPrompt(),
            context.command().prompt(),
            context.maxOutputTokens(),
            context.command().requestId());
    int attempt = 0;
    while (true) {
      try {
        return textProvider.generate(request);
      } catch (ProviderCallException exception) {
        if (exception.retryable() && attempt < context.mapping().maxRetries()) {
          attempt++;
          backoff();
          continue;
        }
        throw exception;
      }
    }
  }

  private TextGenerationProvider.TextGenerationResult callManaged(CallContext context) {
    ManagedBillingGateway.ManagedGatewayRequest request =
        new ManagedBillingGateway.ManagedGatewayRequest(
            context.command().workspaceId(),
            context.provider().providerCode(),
            context.model().externalModelId(),
            Capability.TEXT.name(),
            context.command().task().name(),
            context.command().systemPrompt(),
            context.command().prompt(),
            context.maxOutputTokens(),
            context.mapping().timeoutSeconds(),
            context.idempotencyKey(),
            context.command().requestId());
    int attempt = 0;
    while (true) {
      try {
        ManagedBillingGateway.ManagedGatewayResult response = managedBillingGateway.invoke(request);
        boolean reported = response.inputTokens() != null && response.outputTokens() != null;
        TokenUsage usage =
            new TokenUsage(
                response.inputTokens(),
                response.outputTokens(),
                reported ? UsageSource.PROVIDER_REPORTED : UsageSource.ESTIMATED);
        return new TextGenerationProvider.TextGenerationResult(
            response.outputText(),
            usage,
            response.reportedCostUsd(),
            response.providerRequestId(),
            response.latencyMs());
      } catch (ManagedBillingGateway.ManagedGatewayException exception) {
        if (exception.retryable() && attempt < context.mapping().maxRetries()) {
          attempt++;
          backoff();
          continue;
        }
        throw exception;
      }
    }
  }

  private ProviderCredential pickCredential(UUID workspaceId, UUID providerId) {
    List<ProviderCredential> enabled =
        credentialRepository.listByWorkspaceAndProvider(workspaceId, providerId).stream()
            .filter(ProviderCredential::enabled)
            .toList();
    if (enabled.isEmpty()) {
      throw ApplicationException.validation(
          "CREDENTIAL_REQUIRED", "Add and validate an enabled credential for this provider first.");
    }
    // A validated BYOK credential is preferred over a MANAGED one: managed credentials need the
    // hosted billing gateway (not configured in the local build) and would otherwise block every
    // generation with MANAGED_BILLING_UNAVAILABLE even when a usable BYOK key exists.
    List<ProviderCredential> byok =
        enabled.stream().filter(c -> c.billingMode() == BillingMode.BYOK).toList();
    List<ProviderCredential> preferred = byok.isEmpty() ? enabled : byok;
    Optional<ProviderCredential> valid =
        preferred.stream()
            .filter(credential -> credential.validationStatus() == ValidationStatus.VALID)
            .max(
                Comparator.comparing(
                    ProviderCredential::lastValidatedAt,
                    Comparator.nullsFirst(Comparator.naturalOrder())));
    if (valid.isPresent()) {
      return valid.get();
    }
    return preferred.stream()
        .filter(credential -> credential.validationStatus() == ValidationStatus.UNVALIDATED)
        .findFirst()
        .orElseThrow(() ->
            ApplicationException.conflict(
                "CREDENTIAL_INVALID",
                "No valid credential is available for this provider; validate or replace it."));
  }

  private String decrypt(Provider provider, ProviderCredential credential) {
    try {
      return secretCipher.decrypt(
          credential.encryptedSecret(),
          credential.encryptionKeyVersion(),
          credential.workspaceId() + "|" + provider.id());
    } catch (SecretCipherUnavailableException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new ApplicationException(
          "CREDENTIAL_DECRYPTION_FAILED",
          ErrorCategory.INTERNAL,
          "Stored credential could not be decrypted with the configured key material.",
          exception);
    }
  }

  private void backoff() {
    if (limits.retryBackoff().isZero()) {
      return;
    }
    try {
      Thread.sleep(limits.retryBackoff().toMillis());
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderCallException(
          com.yippilo.studio.application.provider.ai.ProviderFailureType.UNAVAILABLE,
          "Interrupted while waiting before a provider retry.");
    }
  }

  private static long estimateInputTokens(TextGenerationCommand command) {
    long characters =
        (command.systemPrompt() == null ? 0 : command.systemPrompt().length())
            + command.prompt().length();
    return Math.max(1, (long) Math.ceil(characters / 4.0));
  }

  private static int estimateOutputTokens(String text) {
    if (text == null || text.isEmpty()) {
      return 0;
    }
    return (int) Math.max(1, Math.ceil(text.length() / 4.0));
  }

  private static BigDecimal normalize(BigDecimal value) {
    return value.setScale(6, RoundingMode.HALF_UP);
  }

  private static URI toUri(String value) {
    try {
      return URI.create(value);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_PROVIDER", "Invalid provider URL.");
    }
  }
}
