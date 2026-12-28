package com.yippilo.studio.domain.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Recorced reconciliation record for one paid operation (FR-BILL-005, FR-BILL-012): the reserved
 * estimate, the recorded actual (or estimate) cost and how much of the reservation was released.
 */
public record ReconciliationEntry(
    UUID id,
    UUID workspaceId,
    UUID reservationId,
    UUID referenceId,
    BillingLedger ledger,
    BigDecimal estimatedAmount,
    BigDecimal actualAmount,
    BigDecimal releasedAmount,
    String currency,
    ReconciliationOutcome outcome,
    Instant createdAt) {

  public ReconciliationEntry {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(referenceId, "referenceId");
    Objects.requireNonNull(ledger, "ledger");
    requireNonNegative(estimatedAmount, "estimatedAmount");
    if (actualAmount != null) {
      requireNonNegative(actualAmount, "actualAmount");
    }
    requireNonNegative(releasedAmount, "releasedAmount");
    if (currency == null || !currency.trim().matches("[A-Za-z]{3}")) {
      throw new IllegalArgumentException("currency must be a 3-letter ISO code");
    }
    currency = currency.trim().toUpperCase(java.util.Locale.ROOT);
    Objects.requireNonNull(outcome, "outcome");
    Objects.requireNonNull(createdAt, "createdAt");
    estimatedAmount = estimatedAmount.setScale(6, RoundingMode.HALF_UP);
    actualAmount = actualAmount == null ? null : actualAmount.setScale(6, RoundingMode.HALF_UP);
    releasedAmount = releasedAmount.setScale(6, RoundingMode.HALF_UP);
  }

  private static void requireNonNegative(BigDecimal value, String field) {
    if (value == null || value.signum() < 0) {
      throw new IllegalArgumentException(field + " must be >= 0");
    }
  }
}
