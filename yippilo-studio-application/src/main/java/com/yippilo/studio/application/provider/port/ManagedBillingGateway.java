package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * Versioned boundary to the hosted managed-AI billing gateway (FR-AI-013, FR-BILL-002). The real
 * gateway contract (URL, auth, funding, reconciliation) is an external prerequisite; the default
 * local implementation reports {@link #configured()} = false and refuses managed calls explicitly
 * instead of pretending they succeeded or silently falling back to BYOK.
 */
public interface ManagedBillingGateway {

  record ManagedGatewayRequest(
      UUID workspaceId,
      String providerCode,
      String externalModelId,
      String capability,
      String task,
      String systemPrompt,
      String prompt,
      int maxOutputTokens,
      int timeoutSeconds,
      String idempotencyKey,
      String requestId) {}

  record ManagedGatewayResult(
      String outputText,
      Integer inputTokens,
      Integer outputTokens,
      BigDecimal reportedCostUsd,
      String providerRequestId,
      long latencyMs) {}

  record ManagedCreditBalance(String currency, BigDecimal available, BigDecimal reserved) {}

  boolean configured();

  ManagedGatewayResult invoke(ManagedGatewayRequest request);

  default Optional<ManagedCreditBalance> credits(UUID workspaceId, String currency) {
    return Optional.empty();
  }

  /** Failure raised by the gateway adapter with an explicit, transport-neutral classification. */
  class ManagedGatewayException extends RuntimeException {

    private final ProviderFailureType failureType;
    private final boolean retryable;

    public ManagedGatewayException(
        ProviderFailureType failureType, boolean retryable, String message) {
      super(message);
      this.failureType = failureType;
      this.retryable = retryable;
    }

    public ProviderFailureType failureType() {
      return failureType;
    }

    public boolean retryable() {
      return retryable;
    }
  }
}
