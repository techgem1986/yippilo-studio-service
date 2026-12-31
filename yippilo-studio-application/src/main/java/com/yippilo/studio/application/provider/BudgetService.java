package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.provider.port.BudgetRepository;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.SpendReservationRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.provider.BudgetLimit;
import com.yippilo.studio.domain.provider.BudgetPeriod;
import com.yippilo.studio.domain.provider.BudgetScope;
import com.yippilo.studio.domain.provider.BudgetView;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Spending limit configuration and period spend evaluation (FR-AI-012, FR-BILL-007/011). Spend is
 * derived from committed spend reservations so budgets and the reservation gate read one source of
 * truth. Period boundaries are evaluated in UTC.
 */
public final class BudgetService {

  /** Command for configuring a spending limit. */
  public record BudgetCommand(
      BudgetScope scope, UUID targetId, BudgetPeriod period, BigDecimal amount, String currency) {}

  private final BudgetRepository budgetRepository;
  private final CredentialRepository credentialRepository;
  private final SpendReservationRepository spendRepository;
  private final AdminGuard adminGuard;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final TransactionRunner transactions;
  private final AuditPort auditPort;

  public BudgetService(
      BudgetRepository budgetRepository,
      CredentialRepository credentialRepository,
      SpendReservationRepository spendRepository,
      AdminGuard adminGuard,
      IdGenerator idGenerator,
      Clock clock,
      TransactionRunner transactions,
      AuditPort auditPort) {
    this.budgetRepository = budgetRepository;
    this.credentialRepository = credentialRepository;
    this.spendRepository = spendRepository;
    this.adminGuard = adminGuard;
    this.idGenerator = idGenerator;
    this.clock = clock;
    this.transactions = transactions;
    this.auditPort = auditPort;
  }

  public List<BudgetView> list(UUID actorUserId, UUID userId) {
    adminGuard.requireAdmin(actorUserId);
    Instant now = clock.instant();
    return budgetRepository.listByUser(userId).stream()
        .map(limit -> BudgetView.of(limit, spentFor(limit, periodStart(limit.period(), now))))
        .toList();
  }

  public BudgetView setBudget(UUID actorUserId, UUID userId, BudgetCommand command) {
    adminGuard.requireAdmin(actorUserId);
    Instant now = clock.instant();
    BudgetScope scope = command.scope();
    if (scope == null) {
      throw ApplicationException.validation("INVALID_BUDGET_SCOPE", "Budget scope is required.");
    }
    BudgetPeriod period = command.period() == null ? BudgetPeriod.MONTHLY : command.period();
    UUID targetId = normalizeTarget(userId, scope, command.targetId());
    BudgetLimit limit;
    try {
      limit =
          new BudgetLimit(
              idGenerator.nextId(),
              userId,
              scope,
              targetId,
              period,
              command.amount(),
              command.currency(),
              now);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_BUDGET", exception.getMessage());
    }
    return transactions.inTransaction(() -> {
      BudgetLimit stored = budgetRepository.upsert(limit);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "BUDGET_UPDATED",
              "budget",
              stored.id().toString(),
              Map.of(
                  "scope", scope.name(),
                  "period", period.name(),
                  "currency", stored.currency(),
                  "amount", stored.amount().toPlainString())));
      return BudgetView.of(stored, spentFor(stored, periodStart(period, now)));
    });
  }

  public BigDecimal credentialSpentThisMonth(UUID credentialId) {
    Instant monthStart = periodStart(BudgetPeriod.MONTHLY, clock.instant());
    BigDecimal spend = spendRepository.sumByCredentialSince(credentialId, monthStart);
    return spend == null ? BigDecimal.ZERO : spend;
  }

  private UUID normalizeTarget(UUID userId, BudgetScope scope, UUID targetId) {
    return switch (scope) {
      case USER -> {
        if (targetId != null && !targetId.equals(userId)) {
          throw ApplicationException.validation(
              "INVALID_BUDGET_TARGET", "User budgets target the current user.");
        }
        yield null;
      }
      case CREDENTIAL ->
          throw ApplicationException.validation(
              "UNSUPPORTED_BUDGET_SCOPE",
              "Credential budgets were removed; configure a user budget instead.");
      case SERIES -> {
        if (targetId == null) {
          throw ApplicationException.validation(
              "INVALID_BUDGET_TARGET", "Series budgets require a target series id.");
        }
        yield targetId;
      }
    };
  }

  private BigDecimal spentFor(BudgetLimit limit, Instant since) {
    if (since == null) {
      return BigDecimal.ZERO;
    }
    BigDecimal spend =
        switch (limit.scope()) {
          case USER -> spendRepository.sumByUserSince(limit.userId(), since);
          case CREDENTIAL -> spendRepository.sumByCredentialSince(limit.targetId(), since);
          case SERIES -> spendRepository.sumBySeriesSince(limit.targetId(), since);
        };
    return spend == null ? BigDecimal.ZERO : spend;
  }

  /** Start of the UTC day/month containing {@code instant}. */
  public static Instant periodStart(BudgetPeriod period, Instant instant) {
    ZonedDateTime utc = instant.atZone(ZoneOffset.UTC);
    LocalDate date = utc.toLocalDate();
    LocalDate start =
        switch (period) {
          case DAILY -> date;
          case MONTHLY -> date.withDayOfMonth(1);
        };
    return start.atStartOfDay(ZoneOffset.UTC).toInstant();
  }
}
