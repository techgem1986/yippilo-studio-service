package com.yippilo.studio.domain.provider;

import java.math.BigDecimal;
import java.util.UUID;

/** Budget with the committed spend for its current period, as shown in the API. */
public record BudgetView(
    UUID id,
    BudgetScope scope,
    UUID targetId,
    BudgetPeriod period,
    BigDecimal amount,
    String currency,
    BigDecimal spent) {

  public static BudgetView of(BudgetLimit limit, BigDecimal spent) {
    return new BudgetView(
        limit.id(),
        limit.scope(),
        limit.targetId(),
        limit.period(),
        limit.amount(),
        limit.currency(),
        spent == null ? BigDecimal.ZERO : spent);
  }
}
