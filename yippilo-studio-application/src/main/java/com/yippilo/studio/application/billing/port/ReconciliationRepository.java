package com.yippilo.studio.application.billing.port;

import com.yippilo.studio.domain.billing.ReconciliationEntry;
import java.util.List;
import java.util.UUID;

/** Persistence port for reconciliation history (FR-BILL-012). */
public interface ReconciliationRepository {

  ReconciliationEntry append(ReconciliationEntry entry);

  /** Newest-first reconciliation entries for a workspace. */
  List<ReconciliationEntry> listByWorkspace(UUID workspaceId, int limit);
}
