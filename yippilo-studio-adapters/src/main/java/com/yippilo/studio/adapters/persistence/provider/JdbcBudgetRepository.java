package com.yippilo.studio.adapters.persistence.provider;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.provider.port.BudgetRepository;
import com.yippilo.studio.domain.provider.BudgetLimit;
import com.yippilo.studio.domain.provider.BudgetPeriod;
import com.yippilo.studio.domain.provider.BudgetScope;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcBudgetRepository implements BudgetRepository {

  private static final String COLUMNS =
      "id, workspace_id, scope, target_id, period, amount, currency, updated_at";

  private final JdbcClient jdbc;

  public JdbcBudgetRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<BudgetLimit> listByWorkspace(UUID workspaceId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM budget_limits WHERE workspace_id = ?"
                + " ORDER BY scope, target_id NULLS FIRST, period")
        .param(workspaceId)
        .query(this::map)
        .list();
  }

  @Override
  public Optional<BudgetLimit> findCredentialMonthlyBudget(UUID workspaceId, UUID credentialId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM budget_limits WHERE workspace_id = ?"
                + " AND scope = 'CREDENTIAL' AND target_id = ? AND period = 'MONTHLY'")
        .params(workspaceId, credentialId)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<BudgetLimit> findMatching(
      UUID workspaceId, String scope, UUID targetId, String period) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM budget_limits WHERE workspace_id = ? AND scope = ?"
                + " AND target_id IS NOT DISTINCT FROM ? AND period = ?")
        .params(workspaceId, scope, targetId, period)
        .query(this::map)
        .optional();
  }

  @Override
  public BudgetLimit upsert(BudgetLimit limit) {
    return jdbc.sql(
            "INSERT INTO budget_limits (id, workspace_id, scope, target_id, period, amount,"
                + " currency, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, now())"
                + " ON CONFLICT (workspace_id, scope, target_id, period) DO UPDATE SET"
                + " amount = EXCLUDED.amount, currency = EXCLUDED.currency, updated_at = now()"
                + " RETURNING "
                + COLUMNS)
        .params(
            limit.id(),
            limit.workspaceId(),
            limit.scope().name(),
            limit.targetId(),
            limit.period().name(),
            limit.amount(),
            limit.currency())
        .query(this::map)
        .single();
  }

  @Override
  public void deleteCredentialBudgets(UUID workspaceId, UUID credentialId) {
    jdbc.sql(
            "DELETE FROM budget_limits WHERE workspace_id = ? AND scope = 'CREDENTIAL'"
                + " AND target_id = ?")
        .params(workspaceId, credentialId)
        .update();
  }

  private BudgetLimit map(ResultSet rs, int rowNum) throws SQLException {
    BigDecimal amount = rs.getBigDecimal("amount");
    return new BudgetLimit(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        BudgetScope.valueOf(rs.getString("scope")),
        rs.getObject("target_id", UUID.class),
        BudgetPeriod.valueOf(rs.getString("period")),
        amount,
        rs.getString("currency"),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
