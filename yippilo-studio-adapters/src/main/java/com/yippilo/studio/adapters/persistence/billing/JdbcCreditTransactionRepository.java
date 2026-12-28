package com.yippilo.studio.adapters.persistence.billing;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.billing.port.CreditTransactionRepository;
import com.yippilo.studio.domain.billing.BillingLedger;
import com.yippilo.studio.domain.billing.CreditTransaction;
import com.yippilo.studio.domain.billing.CreditTransactionType;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Append-only ledger adapter (FR-BILL-003): only INSERT and SELECT statements exist here, so a
 * recorded transaction can never be edited or removed through the application.
 */
@Repository
public class JdbcCreditTransactionRepository implements CreditTransactionRepository {

  private static final String COLUMNS =
      "id, billing_account_id, workspace_id, ledger, transaction_type, amount, currency,"
          + " reference_id, description, created_at";

  private final JdbcClient jdbc;

  public JdbcCreditTransactionRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public CreditTransaction append(CreditTransaction transaction) {
    jdbc.sql(
            "INSERT INTO credit_transactions (id, billing_account_id, workspace_id, ledger,"
                + " transaction_type, amount, currency, reference_id, description, created_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz)")
        .params(
            transaction.id(),
            transaction.billingAccountId(),
            transaction.workspaceId(),
            transaction.ledger().name(),
            transaction.type().name(),
            transaction.amount(),
            transaction.currency(),
            transaction.referenceId(),
            transaction.description(),
            JsonCodec.toDb(transaction.createdAt()))
        .update();
    return transaction;
  }

  @Override
  public List<CreditTransaction> listByWorkspace(
      UUID workspaceId, BillingLedger ledger, int offset, int limit) {
    if (ledger == null) {
      return jdbc.sql(
              "SELECT "
                  + COLUMNS
                  + " FROM credit_transactions WHERE workspace_id = ?"
                  + " ORDER BY created_at DESC, id LIMIT ? OFFSET ?")
          .params(workspaceId, Math.max(1, limit), Math.max(0, offset))
          .query(this::map)
          .list();
    }
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM credit_transactions WHERE workspace_id = ? AND ledger ="
                + " ? ORDER BY created_at DESC, id LIMIT ? OFFSET ?")
        .params(workspaceId, ledger.name(), Math.max(1, limit), Math.max(0, offset))
        .query(this::map)
        .list();
  }

  @Override
  public long countByWorkspace(UUID workspaceId, BillingLedger ledger) {
    if (ledger == null) {
      return jdbc.sql("SELECT count(*) FROM credit_transactions WHERE workspace_id = ?")
          .param(workspaceId)
          .query(Long.class)
          .single();
    }
    return jdbc.sql(
            "SELECT count(*) FROM credit_transactions WHERE workspace_id = ? AND ledger = ?")
        .params(workspaceId, ledger.name())
        .query(Long.class)
        .single();
  }

  @Override
  public LedgerTotals totals(UUID workspaceId, BillingLedger ledger, String currency) {
    String currencyValue =
        currency == null ? "" : currency.trim().toUpperCase(java.util.Locale.ROOT);
    return jdbc.sql(
            "SELECT"
                + " COALESCE(SUM(amount) FILTER (WHERE transaction_type = 'TOPUP'), 0) AS top_up,"
                + " COALESCE(SUM(amount) FILTER (WHERE transaction_type = 'RESERVE'), 0) AS reserve,"
                + " COALESCE(SUM(amount) FILTER (WHERE transaction_type = 'DEBIT'), 0) AS debit,"
                + " COALESCE(SUM(amount) FILTER (WHERE transaction_type = 'RELEASE'), 0) AS release,"
                + " COALESCE(SUM(amount) FILTER (WHERE transaction_type = 'REFUND'), 0) AS refund"
                + " FROM credit_transactions WHERE workspace_id = ? AND ledger = ? AND currency = ?")
        .params(workspaceId, ledger.name(), currencyValue)
        .query((rs, rowNum) ->
            new LedgerTotals(
                rs.getBigDecimal("top_up"),
                rs.getBigDecimal("reserve"),
                rs.getBigDecimal("debit"),
                rs.getBigDecimal("release"),
                rs.getBigDecimal("refund")))
        .single();
  }

  private CreditTransaction map(ResultSet rs, int rowNum) throws SQLException {
    BigDecimal amount = rs.getBigDecimal("amount");
    return new CreditTransaction(
        rs.getObject("id", UUID.class),
        rs.getObject("billing_account_id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        BillingLedger.valueOf(rs.getString("ledger")),
        CreditTransactionType.valueOf(rs.getString("transaction_type")),
        amount,
        rs.getString("currency"),
        rs.getObject("reference_id", UUID.class),
        rs.getString("description"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
