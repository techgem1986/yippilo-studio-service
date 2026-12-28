package com.yippilo.studio.application.billing;

import com.yippilo.studio.application.billing.port.BillingAccountRepository;
import com.yippilo.studio.application.billing.port.CreditTransactionRepository;
import com.yippilo.studio.application.billing.port.CreditTransactionRepository.LedgerTotals;
import com.yippilo.studio.application.billing.port.ReconciliationRepository;
import com.yippilo.studio.application.provider.port.ManagedBillingGateway;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.billing.BillingAccount;
import com.yippilo.studio.domain.billing.BillingLedger;
import com.yippilo.studio.domain.billing.CreditTransaction;
import com.yippilo.studio.domain.billing.CreditTransactionType;
import com.yippilo.studio.domain.billing.ReconciliationEntry;
import com.yippilo.studio.domain.billing.ReconciliationOutcome;
import com.yippilo.studio.domain.provider.BillingMode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Immutable billing ledger for both BYOK and managed credits (FR-BILL-001..003, FR-BILL-009,
 * FR-BILL-011, FR-BILL-012). Every admitted provider call reserves credits, every settled call
 * debits the final cost (actual when the provider reported it, otherwise the estimate) and releases
 * the unused reservation; failures release the whole hold. Entries are append-only and carry the
 * reservation (as {@code referenceId}) so each charge is traceable.
 */
public final class BillingLedgerService {

  /** Billing account with its derived net credit position. */
  public record AccountView(BillingAccount account, BigDecimal balance) {}

  /** Managed credit position for one currency. */
  public record CreditPosition(String currency, BigDecimal available, BigDecimal reserved) {}

  /** One page of immutable ledger entries. */
  public record TransactionPage(
      List<CreditTransaction> items, int page, int size, long totalElements) {}

  /** Managed credit balances per currency plus whether the hosted gateway is configured. */
  public record CreditsView(List<CreditPosition> managedCredits, boolean gatewayConfigured) {}

  private static final int MAX_PAGE_SIZE = 200;
  private static final int MAX_RECONCILIATIONS = 100;
  private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP);

  private final BillingAccountRepository accountRepository;
  private final CreditTransactionRepository transactionRepository;
  private final ReconciliationRepository reconciliationRepository;
  private final ManagedBillingGateway managedBillingGateway;
  private final WorkspaceService workspaceService;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public BillingLedgerService(
      BillingAccountRepository accountRepository,
      CreditTransactionRepository transactionRepository,
      ReconciliationRepository reconciliationRepository,
      ManagedBillingGateway managedBillingGateway,
      WorkspaceService workspaceService,
      IdGenerator idGenerator,
      Clock clock) {
    this.accountRepository = accountRepository;
    this.transactionRepository = transactionRepository;
    this.reconciliationRepository = reconciliationRepository;
    this.managedBillingGateway = managedBillingGateway;
    this.workspaceService = workspaceService;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  /** Holds the estimated cost of a paid operation before it runs (FR-BILL-008, FR-AI-012). */
  public void recordReserve(
      UUID workspaceId,
      BillingMode mode,
      String currency,
      BigDecimal amount,
      UUID referenceId,
      String description) {
    append(
        workspaceId,
        mode,
        CreditTransactionType.RESERVE,
        amount,
        currency,
        referenceId,
        description);
  }

  /** Charges the final cost of a completed operation. */
  public void recordDebit(
      UUID workspaceId,
      BillingMode mode,
      String currency,
      BigDecimal amount,
      UUID referenceId,
      String description) {
    append(
        workspaceId, mode, CreditTransactionType.DEBIT, amount, currency, referenceId, description);
  }

  /** Returns unused held credits (operation failed or cost below the estimate). */
  public void recordRelease(
      UUID workspaceId,
      BillingMode mode,
      String currency,
      BigDecimal amount,
      UUID referenceId,
      String description) {
    append(
        workspaceId,
        mode,
        CreditTransactionType.RELEASE,
        amount,
        currency,
        referenceId,
        description);
  }

  /** Returns charged credits to the workspace (FR-BILL-009). */
  public void recordRefund(
      UUID workspaceId,
      BillingMode mode,
      String currency,
      BigDecimal amount,
      UUID referenceId,
      String description) {
    append(
        workspaceId,
        mode,
        CreditTransactionType.REFUND,
        amount,
        currency,
        referenceId,
        description);
  }

  /** Adds managed credits to the workspace (FR-BILL-002 top-up). */
  public void recordTopUp(
      UUID workspaceId, String currency, BigDecimal amount, UUID referenceId, String description) {
    append(
        workspaceId,
        BillingMode.MANAGED,
        CreditTransactionType.TOPUP,
        amount,
        currency,
        referenceId,
        description);
  }

  /** Records how a reservation was reconciled (actual vs estimated, released amount, outcome). */
  public void recordReconciliation(
      UUID workspaceId,
      UUID reservationId,
      UUID referenceId,
      BillingMode mode,
      BigDecimal estimatedAmount,
      BigDecimal actualAmount,
      BigDecimal releasedAmount,
      String currency,
      ReconciliationOutcome outcome) {
    reconciliationRepository.append(
        new ReconciliationEntry(
            idGenerator.nextId(),
            workspaceId,
            reservationId,
            referenceId,
            ledgerOf(mode),
            estimatedAmount == null ? ZERO : estimatedAmount,
            actualAmount,
            releasedAmount == null ? ZERO : releasedAmount,
            currency,
            outcome,
            clock.instant()));
  }

  /** Separate BYOK and managed billing accounts with their derived credit position. */
  public List<AccountView> accounts(UUID actorUserId, UUID workspaceId) {
    workspaceService.get(workspaceId, actorUserId);
    List<AccountView> views = new ArrayList<>();
    for (BillingAccount account : accountRepository.listByWorkspace(workspaceId)) {
      LedgerTotals totals =
          transactionRepository.totals(workspaceId, account.ledger(), account.currency());
      views.add(new AccountView(account, netPosition(totals)));
    }
    return views;
  }

  /** Managed credits per currency plus whether the hosted gateway is configured. */
  public CreditsView credits(UUID actorUserId, UUID workspaceId) {
    workspaceService.get(workspaceId, actorUserId);
    List<CreditPosition> positions = new ArrayList<>();
    for (BillingAccount account : accountRepository.listByWorkspace(workspaceId)) {
      if (account.ledger() != BillingLedger.MANAGED) {
        continue;
      }
      LedgerTotals totals =
          transactionRepository.totals(workspaceId, account.ledger(), account.currency());
      positions.add(
          new CreditPosition(account.currency(), netPosition(totals), reservedAmount(totals)));
    }
    return new CreditsView(positions, managedBillingGateway.configured());
  }

  /** Paginated immutable ledger entries, optionally filtered to one ledger. */
  public TransactionPage transactions(
      UUID actorUserId, UUID workspaceId, String ledger, int page, int size) {
    workspaceService.get(workspaceId, actorUserId);
    BillingLedger parsed = null;
    if (ledger != null && !ledger.isBlank()) {
      parsed =
          BillingLedger.parse(ledger)
              .orElseThrow(() ->
                  ApplicationException.validation(
                      "INVALID_LEDGER", "ledger must be BYOK or MANAGED."));
    }
    int safePage = Math.max(0, page);
    int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
    List<CreditTransaction> items =
        transactionRepository.listByWorkspace(workspaceId, parsed, safePage * safeSize, safeSize);
    long total = transactionRepository.countByWorkspace(workspaceId, parsed);
    return new TransactionPage(items, safePage, safeSize, total);
  }

  /** Reconciliation history (actual vs estimated cost) newest first. */
  public List<ReconciliationEntry> reconciliation(UUID actorUserId, UUID workspaceId) {
    workspaceService.get(workspaceId, actorUserId);
    return reconciliationRepository.listByWorkspace(workspaceId, MAX_RECONCILIATIONS);
  }

  private void append(
      UUID workspaceId,
      BillingMode mode,
      CreditTransactionType type,
      BigDecimal amount,
      String currency,
      UUID referenceId,
      String description) {
    if (amount == null || amount.signum() == 0) {
      return;
    }
    Instant now = clock.instant();
    BillingLedger ledger = ledgerOf(mode);
    BillingAccount account = accountRepository.findOrCreate(workspaceId, ledger, currency, now);
    transactionRepository.append(
        new CreditTransaction(
            idGenerator.nextId(),
            account.id(),
            workspaceId,
            ledger,
            type,
            amount,
            currency,
            referenceId,
            description,
            now));
  }

  private static BillingLedger ledgerOf(BillingMode mode) {
    return mode == BillingMode.MANAGED ? BillingLedger.MANAGED : BillingLedger.BYOK;
  }

  /**
   * Net credit position: top-ups plus releases and refunds minus reservations. A reservation holds
   * credits until it is either released or consumed by a debit, so debits are already reflected by
   * not releasing the matching reservation.
   */
  static BigDecimal netPosition(LedgerTotals totals) {
    return totals.topUp().add(totals.release()).add(totals.refund()).subtract(totals.reserve());
  }

  /** Credits currently held by open reservations. */
  static BigDecimal reservedAmount(LedgerTotals totals) {
    BigDecimal reserved = totals.reserve().subtract(totals.release()).subtract(totals.debit());
    return reserved.signum() < 0 ? ZERO : reserved;
  }
}
