package com.yippilo.studio.application.automation;

import com.yippilo.studio.application.provider.port.BudgetRepository;
import com.yippilo.studio.application.provider.port.UsageRepository;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.provider.BudgetLimit;
import com.yippilo.studio.domain.provider.BudgetPeriod;
import com.yippilo.studio.domain.provider.BudgetScope;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Admission check run before an automation workflow starts (FR-AUTO-009, FR-BILL-008). Spend is the
 * recorded usage cost (actual cost when the provider reported one, otherwise the estimate) within
 * the UTC day/month window; limits come from the automation configuration itself ({@code
 * dailyLimit}/{@code monthlyLimit}) and from workspace-scoped budgets.
 */
public final class AutomationAdmissionService {

  /** Outcome of the admission check; a denial carries an explicit code and explanation. */
  public record Decision(boolean allowed, String code, String detail) {

    public static Decision permit() {
      return new Decision(true, null, null);
    }

    public static Decision deny(String code, String detail) {
      return new Decision(false, code, detail);
    }
  }

  private final BudgetRepository budgetRepository;
  private final UsageRepository usageRepository;
  private final Clock clock;

  public AutomationAdmissionService(
      BudgetRepository budgetRepository, UsageRepository usageRepository, Clock clock) {
    this.budgetRepository = budgetRepository;
    this.usageRepository = usageRepository;
    this.clock = clock;
  }

  public Decision check(AutomationConfig config) {
    Instant now = clock.instant();
    Optional<BigDecimal> dailyLimit = configLimit(config, "dailyLimit");
    Optional<BigDecimal> monthlyLimit = configLimit(config, "monthlyLimit");
    for (BudgetLimit budget : budgetRepository.listByWorkspace(config.workspaceId())) {
      if (budget.scope() != BudgetScope.WORKSPACE || budget.targetId() != null) {
        continue;
      }
      if (budget.period() == BudgetPeriod.DAILY) {
        dailyLimit = keepStrictest(dailyLimit, budget.amount());
      } else if (budget.period() == BudgetPeriod.MONTHLY) {
        monthlyLimit = keepStrictest(monthlyLimit, budget.amount());
      }
    }
    if (dailyLimit.isPresent()) {
      BigDecimal spent = spendSince(config.workspaceId(), startOfUtcDay(now), now);
      if (spent.compareTo(dailyLimit.get()) >= 0) {
        return Decision.deny(
            "AUTOMATION_BUDGET_EXHAUSTED",
            "Daily AI budget is exhausted ("
                + spent.stripTrailingZeros().toPlainString()
                + " of "
                + dailyLimit.get().stripTrailingZeros().toPlainString()
                + ").");
      }
    }
    if (monthlyLimit.isPresent()) {
      BigDecimal spent = spendSince(config.workspaceId(), startOfUtcMonth(now), now);
      if (spent.compareTo(monthlyLimit.get()) >= 0) {
        return Decision.deny(
            "AUTOMATION_BUDGET_EXHAUSTED",
            "Monthly AI budget is exhausted ("
                + spent.stripTrailingZeros().toPlainString()
                + " of "
                + monthlyLimit.get().stripTrailingZeros().toPlainString()
                + ").");
      }
    }
    return Decision.permit();
  }

  private BigDecimal spendSince(UUID workspaceId, Instant from, Instant to) {
    BigDecimal total = BigDecimal.ZERO;
    for (UsageRepository.UsageTotals totals :
        usageRepository.summarizeByProvider(workspaceId, from, to)) {
      BigDecimal estimated =
          totals.estimatedCost() == null ? BigDecimal.ZERO : totals.estimatedCost();
      BigDecimal actual = totals.actualCost() == null ? BigDecimal.ZERO : totals.actualCost();
      total = total.add(estimated.max(actual));
    }
    return total;
  }

  private static Optional<BigDecimal> configLimit(AutomationConfig config, String key) {
    Object raw = config.budget() == null ? null : config.budget().get(key);
    if (raw == null) {
      return Optional.empty();
    }
    try {
      BigDecimal value = new BigDecimal(String.valueOf(raw).trim());
      return value.signum() > 0 ? Optional.of(value) : Optional.empty();
    } catch (NumberFormatException exception) {
      // An unparsable budget entry is ignored here and validated by the API layer.
      return Optional.empty();
    }
  }

  private static Optional<BigDecimal> keepStrictest(
      Optional<BigDecimal> current, BigDecimal candidate) {
    if (candidate == null || candidate.signum() <= 0) {
      return current;
    }
    return current.map(existing -> existing.min(candidate)).or(() -> Optional.of(candidate));
  }

  private static Instant startOfUtcDay(Instant now) {
    ZonedDateTime utc = now.atZone(ZoneOffset.UTC);
    return utc.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
  }

  private static Instant startOfUtcMonth(Instant now) {
    ZonedDateTime utc = now.atZone(ZoneOffset.UTC);
    return utc.toLocalDate().withDayOfMonth(1).atStartOfDay(ZoneOffset.UTC).toInstant();
  }
}
