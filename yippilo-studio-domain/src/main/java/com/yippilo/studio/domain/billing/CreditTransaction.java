package com.yippilo.studio.domain.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable append-only ledger entry (FR-BILL-003). Amounts are always positive magnitudes; the
 * direction is implied by {@code transactionType}. A {@code referenceId} (reservation, usage or
 * top-up reference) makes every charge traceable back to the operation that caused it.
 */
public record CreditTransaction(
    UUID id,
    UUID billingAccountId,
    UUID workspaceId,
    BillingLedger ledger,
    CreditTransactionType type,
    BigDecimal amount,
    String currency,
    UUID referenceId,
    String description,
    Instant createdAt) {

  private static final int MAX_DESCRIPTION = 400;

  public CreditTransaction {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(billingAccountId, "billingAccountId");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(ledger, "ledger");
    Objects.requireNonNull(type, "type");
    if (amount == null || amount.signum() < 0) {
      throw new IllegalArgumentException("amount must be >= 0");
    }
    amount = amount.setScale(6, RoundingMode.HALF_UP);
    if (currency == null || !currency.trim().matches("[A-Za-z]{3}")) {
      throw new IllegalArgumentException("currency must be a 3-letter ISO code");
    }
    currency = currency.trim().toUpperCase(java.util.Locale.ROOT);
    Objects.requireNonNull(referenceId, "referenceId");
    description = description == null ? "" : description.trim();
    if (description.length() > MAX_DESCRIPTION) {
      description = description.substring(0, MAX_DESCRIPTION);
    }
    Objects.requireNonNull(createdAt, "createdAt");
  }
}
