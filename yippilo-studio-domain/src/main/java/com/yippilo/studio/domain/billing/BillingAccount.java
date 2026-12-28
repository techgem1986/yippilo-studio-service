package com.yippilo.studio.domain.billing;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Workspace billing account for one ledger and currency (FR-BILL-001, FR-BILL-002, FR-BILL-011).
 */
public record BillingAccount(
    UUID id, UUID workspaceId, BillingLedger ledger, String currency, Instant createdAt) {

  public BillingAccount {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(ledger, "ledger");
    if (currency == null || !currency.trim().matches("[A-Za-z]{3}")) {
      throw new IllegalArgumentException("currency must be a 3-letter ISO code");
    }
    currency = currency.trim().toUpperCase(java.util.Locale.ROOT);
    Objects.requireNonNull(createdAt, "createdAt");
  }
}
