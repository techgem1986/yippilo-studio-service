package com.yippilo.studio.domain.billing;

/** Kind of immutable ledger entry (FR-BILL-003, FR-BILL-009). */
public enum CreditTransactionType {
  /** Credits held before a paid operation runs. */
  RESERVE,
  /** Final charge for a completed operation. */
  DEBIT,
  /** Held credits returned when an operation did not complete. */
  RELEASE,
  /** Charged credits returned by a refund. */
  REFUND,
  /** Managed credits added to the workspace. */
  TOPUP;
}
