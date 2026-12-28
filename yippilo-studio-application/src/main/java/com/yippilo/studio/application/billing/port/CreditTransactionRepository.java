package com.yippilo.studio.application.billing.port;

import com.yippilo.studio.domain.billing.BillingLedger;
import com.yippilo.studio.domain.billing.CreditTransaction;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Append-only ledger port (FR-BILL-003). There is intentionally no update or delete operation: a
 * recorded entry stays forever so every charge keeps a traceable reference.
 */
public interface CreditTransactionRepository {

  /** Sums per transaction type for one workspace ledger and currency. */
  record LedgerTotals(
      BigDecimal topUp,
      BigDecimal reserve,
      BigDecimal debit,
      BigDecimal release,
      BigDecimal refund) {

    public static LedgerTotals zero() {
      BigDecimal zero = BigDecimal.ZERO;
      return new LedgerTotals(zero, zero, zero, zero, zero);
    }
  }

  CreditTransaction append(CreditTransaction transaction);

  /** Newest-first ledger entries for a workspace, optionally restricted to one ledger. */
  List<CreditTransaction> listByWorkspace(
      UUID workspaceId, BillingLedger ledger, int offset, int limit);

  long countByWorkspace(UUID workspaceId, BillingLedger ledger);

  LedgerTotals totals(UUID workspaceId, BillingLedger ledger, String currency);
}
