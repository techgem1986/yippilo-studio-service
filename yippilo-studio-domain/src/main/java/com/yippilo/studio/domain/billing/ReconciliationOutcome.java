package com.yippilo.studio.domain.billing;

/** How a spend reservation was reconciled against the recorded cost (FR-BILL-005, FR-BILL-012). */
public enum ReconciliationOutcome {
  /** Completed: actual/estimated cost debited and any unused reservation released. */
  RECONCILED,
  /** Operation failed before spending: the whole reservation was released. */
  RELEASED,
  /** Charged amount returned to the workspace (FR-BILL-009). */
  REFUNDED,
  /** Operation failed after a partial charge was recorded. */
  FAILED;
}
