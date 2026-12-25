package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.provider.port.BudgetRepository;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.SpendReservationRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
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
import java.util.Optional;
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
  private final WorkspaceService workspaceService;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final TransactionRunner transactions;
  private final AuditPort auditPort;

  public BudgetService(
      BudgetRepository budgetRepository,
      CredentialRepository credentialRepository,
      SpendReservationRepository spendRepository,
      WorkspaceService workspaceService,
      IdGenerator idGenerator,
      Clock clock,
      TransactionRunner transactions,
      AuditPort auditPort) {
    this.budgetRepository = budgetRepository;
    this.credentialRepository = credentialRepository;
    this.spendRepository = spendRepository;
    this.workspaceService = workspaceService;
    this.idGenerator = idGenerator;
    this.clock = clock;
    this.transactions = transactions;
    this.auditPort = auditPort;
  }

  public List<BudgetView> list(UUID actorUserId, UUID workspaceId) {
    WorkspaceAccess.requireMember(workspaceService, workspaceId, actorUserId);
    Instant now = clock.instant();
    return budgetRepository.listByWorkspace(workspaceId).stream()
        .map(limit -> BudgetView.of(limit, spentFor(limit, periodStart(limit.period(), now))))
        .toList();
  }

  public BudgetView setBudget(UUID actorUserId, UUID workspaceId, BudgetCommand command) {
    WorkspaceAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    Instant now = clock.instant();
    BudgetScope scope = command.scope();
    if (scope == null) {
      throw ApplicationException.validation("INVALID_BUDGET_SCOPE", "Budget scope is required.");
    }
    BudgetPeriod period = command.period() == null ? BudgetPeriod.MONTHLY : command.period();
    UUID targetId = normalizeTarget(workspaceId, scope, command.targetId());
    BudgetLimit limit;
    try {
      limit =
          new BudgetLimit(
              idGenerator.nextId(),
              workspaceId,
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
              workspaceId,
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

  public Optional<BudgetLimit> credentialMonthlyBudget(UUID workspaceId, UUID credentialId) {
    return budgetRepository.findCredentialMonthlyBudget(workspaceId, credentialId);
  }

  public BigDecimal credentialSpentThisMonth(UUID credentialId) {
    Instant monthStart = periodStart(BudgetPeriod.MONTHLY, clock.instant());
    BigDecimal spend = spendRepository.sumByCredentialSince(credentialId, monthStart);
    return spend == null ? BigDecimal.ZERO : spend;
  }

  /** Upserts a credential-scope monthly limit; the caller has already authorised the admin. */
  public BudgetLimit upsertCredentialMonthlyBudget(
      UUID workspaceId, UUID credentialId, BigDecimal amount, String currency, UUID actorUserId) {
    Instant now = clock.instant();
    BudgetLimit limit;
    try {
      limit =
          new BudgetLimit(
              idGenerator.nextId(),
              workspaceId,
              BudgetScope.CREDENTIAL,
              credentialId,
              BudgetPeriod.MONTHLY,
              amount,
              currency == null ? "USD" : currency,
              now);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_BUDGET", exception.getMessage());
    }
    BudgetLimit stored = budgetRepository.upsert(limit);
    auditPort.record(
        new AuditEntry(
            workspaceId,
            actorUserId,
            "BUDGET_UPDATED",
            "budget",
            stored.id().toString(),
            Map.of(
                "scope", BudgetScope.CREDENTIAL.name(),
                "period", BudgetPeriod.MONTHLY.name(),
                "currency", stored.currency(),
                "amount", stored.amount().toPlainString())));
    return stored;
  }

  private UUID normalizeTarget(UUID workspaceId, BudgetScope scope, UUID targetId) {
    return switch (scope) {
      case WORKSPACE -> {
        if (targetId != null && !targetId.equals(workspaceId)) {
          throw ApplicationException.validation(
              "INVALID_BUDGET_TARGET", "Workspace budgets target the current workspace.");
        }
        yield null;
      }
      case CREDENTIAL -> {
        if (targetId == null) {
          throw ApplicationException.validation(
              "INVALID_BUDGET_TARGET", "Credential budgets require a target credential id.");
        }
        credentialRepository
            .findById(targetId)
            .filter(credential -> credential.workspaceId().equals(workspaceId))
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "CREDENTIAL_NOT_FOUND", "Credential not found in this workspace."));
        yield targetId;
      }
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
          case WORKSPACE -> spendRepository.sumByWorkspaceSince(limit.workspaceId(), since);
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
