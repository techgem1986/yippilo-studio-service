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

  /** Sums per transaction type for one user ledger and currency. */
  record LedgerTotals(
      BigDecimal topUp,
      BigDecimal reserve,
      BigDecimal debit,
      BigDecimal release,
      BigDecimal refund) {}

  CreditTransaction append(CreditTransaction transaction);

  /** Newest-first ledger entries for a user, optionally restricted to one ledger. */
  List<CreditTransaction> listByUser(UUID userId, BillingLedger ledger, int offset, int limit);

  long countByUser(UUID userId, BillingLedger ledger);

  LedgerTotals totals(UUID userId, BillingLedger ledger, String currency);
}
