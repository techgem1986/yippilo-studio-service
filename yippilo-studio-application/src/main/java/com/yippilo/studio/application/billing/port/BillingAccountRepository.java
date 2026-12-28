package com.yippilo.studio.application.billing.port;

import com.yippilo.studio.domain.billing.BillingAccount;
import com.yippilo.studio.domain.billing.BillingLedger;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistence port for workspace billing accounts (FR-BILL-001, FR-BILL-002). */
public interface BillingAccountRepository {

  /** Returns the account for the workspace/ledger/currency, creating it on first use. */
  BillingAccount findOrCreate(UUID workspaceId, BillingLedger ledger, String currency, Instant now);

  List<BillingAccount> listByWorkspace(UUID workspaceId);
}
