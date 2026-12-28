package com.yippilo.studio.adapters.persistence.billing;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.billing.port.BillingAccountRepository;
import com.yippilo.studio.domain.billing.BillingAccount;
import com.yippilo.studio.domain.billing.BillingLedger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Explicit SQL adapter for billing accounts (FR-BILL-001, FR-BILL-002). */
@Repository
public class JdbcBillingAccountRepository implements BillingAccountRepository {

  private static final String COLUMNS = "id, workspace_id, ledger, currency, created_at";

  private final JdbcClient jdbc;

  public JdbcBillingAccountRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public BillingAccount findOrCreate(
      UUID workspaceId, BillingLedger ledger, String currency, Instant now) {
    String normalized = currency == null ? "" : currency.trim().toUpperCase(java.util.Locale.ROOT);
    jdbc.sql(
            "INSERT INTO billing_accounts (id, workspace_id, ledger, currency, created_at)"
                + " VALUES (?, ?, ?, ?, ?::timestamptz) ON CONFLICT (workspace_id, ledger, currency)"
                + " DO NOTHING")
        .params(UUID.randomUUID(), workspaceId, ledger.name(), normalized, JsonCodec.toDb(now))
        .update();
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM billing_accounts WHERE workspace_id = ? AND ledger = ?"
                + " AND currency = ?")
        .params(workspaceId, ledger.name(), normalized)
        .query(this::map)
        .single();
  }

  @Override
  public List<BillingAccount> listByWorkspace(UUID workspaceId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM billing_accounts WHERE workspace_id = ?"
                + " ORDER BY ledger, currency")
        .param(workspaceId)
        .query(this::map)
        .list();
  }

  private BillingAccount map(ResultSet rs, int rowNum) throws SQLException {
    return new BillingAccount(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        BillingLedger.valueOf(rs.getString("ledger")),
        rs.getString("currency"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
