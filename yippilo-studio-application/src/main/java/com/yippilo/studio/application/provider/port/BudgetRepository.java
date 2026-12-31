package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.BudgetLimit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BudgetRepository {

  List<BudgetLimit> listByUser(UUID userId);

  Optional<BudgetLimit> findCredentialMonthlyBudget(UUID userId, UUID credentialId);

  Optional<BudgetLimit> findMatching(UUID userId, String scope, UUID targetId, String period);

  /** Upserts by (user, scope, target, period) and returns the stored row (with its id). */
  BudgetLimit upsert(BudgetLimit limit);

  void deleteCredentialBudgets(UUID userId, UUID credentialId);
}
