package com.yippilo.studio.domain.provider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable record of a provider call attempt and its token/cost usage (FR-AI-010,
 * FR-BILL-004..006). Cost type and usage source make clear whether numbers are provider-reported
 * (actual) or estimated.
 */
public record GenerationUsage(
    UUID id,
    UUID userId,
    UUID credentialId,
    UUID providerId,
    UUID modelId,
    TaskType task,
    BillingMode billingMode,
    UsageStatus status,
    String failureClass,
    Integer inputTokens,
    Integer outputTokens,
    BigDecimal quantity,
    String unit,
    BigDecimal estimatedCost,
    BigDecimal actualCost,
    CostType costType,
    UsageSource usageSource,
    String currency,
    String idempotencyKey,
    UUID reservationId,
    String requestId,
    Instant createdAt,
    boolean costKnown,
    int attempts) {

  /** A single-attempt record whose cost is known. */
  public GenerationUsage(
      UUID id,
      UUID userId,
      UUID credentialId,
      UUID providerId,
      UUID modelId,
      TaskType task,
      BillingMode billingMode,
      UsageStatus status,
      String failureClass,
      Integer inputTokens,
      Integer outputTokens,
      BigDecimal quantity,
      String unit,
      BigDecimal estimatedCost,
      BigDecimal actualCost,
      CostType costType,
      UsageSource usageSource,
      String currency,
      String idempotencyKey,
      UUID reservationId,
      String requestId,
      Instant createdAt) {
    this(
        id, userId, credentialId, providerId, modelId, task, billingMode, status, failureClass,
        inputTokens, outputTokens, quantity, unit, estimatedCost, actualCost, costType,
        usageSource, currency, idempotencyKey, reservationId, requestId, createdAt, true, 1);
  }

  public GenerationUsage {
    attempts = Math.max(1, attempts);
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(providerId, "providerId");
    Objects.requireNonNull(task, "task");
    Objects.requireNonNull(billingMode, "billingMode");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(costType, "costType");
    Objects.requireNonNull(usageSource, "usageSource");
    Objects.requireNonNull(currency, "currency");
    if (estimatedCost == null || estimatedCost.signum() < 0) {
      throw new IllegalArgumentException("estimatedCost must be >= 0");
    }
    if (actualCost != null && actualCost.signum() < 0) {
      throw new IllegalArgumentException("actualCost must be >= 0");
    }
    Objects.requireNonNull(createdAt, "createdAt");
  }
}
