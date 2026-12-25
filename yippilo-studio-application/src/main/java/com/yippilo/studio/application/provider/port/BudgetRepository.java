package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.BudgetLimit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BudgetRepository {

  List<BudgetLimit> listByWorkspace(UUID workspaceId);

  Optional<BudgetLimit> findCredentialMonthlyBudget(UUID workspaceId, UUID credentialId);

  Optional<BudgetLimit> findMatching(UUID workspaceId, String scope, UUID targetId, String period);

  /** Upserts by (workspace, scope, target, period) and returns the stored row (with its id). */
  BudgetLimit upsert(BudgetLimit limit);

  void deleteCredentialBudgets(UUID workspaceId, UUID credentialId);
}
