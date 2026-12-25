package com.yippilo.studio.domain.provider;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Configured spending limit (FR-AI-012, FR-BILL-007, FR-BILL-011). */
public record BudgetLimit(
    UUID id,
    UUID workspaceId,
    BudgetScope scope,
    UUID targetId,
    BudgetPeriod period,
    BigDecimal amount,
    String currency,
    Instant updatedAt) {

  public BudgetLimit {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(scope, "scope");
    Objects.requireNonNull(period, "period");
    if (amount == null || amount.signum() < 0) {
      throw new IllegalArgumentException("amount must be >= 0");
    }
    amount = amount.setScale(6, RoundingMode.HALF_UP);
    if (currency == null || !currency.trim().toUpperCase(Locale.ROOT).matches("[A-Z]{3}")) {
      throw new IllegalArgumentException("currency must be a 3-letter ISO code");
    }
    currency = currency.trim().toUpperCase(Locale.ROOT);
    Objects.requireNonNull(updatedAt, "updatedAt");
  }
}
