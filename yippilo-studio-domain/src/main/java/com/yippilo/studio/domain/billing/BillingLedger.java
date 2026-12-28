package com.yippilo.studio.domain.billing;

import java.util.Locale;
import java.util.Optional;

/** Separate billing ledgers for bring-your-own-key and managed credits (FR-AI-013). */
public enum BillingLedger {
  BYOK,
  MANAGED;

  public static Optional<BillingLedger> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(BillingLedger.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
