package com.yippilo.studio.adapters.persistence.billing;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.billing.port.ReconciliationRepository;
import com.yippilo.studio.domain.billing.BillingLedger;
import com.yippilo.studio.domain.billing.ReconciliationEntry;
import com.yippilo.studio.domain.billing.ReconciliationOutcome;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Explicit SQL adapter for reconciliation history (FR-BILL-012). */
@Repository
public class JdbcReconciliationRepository implements ReconciliationRepository {

  private static final String COLUMNS =
      "id, workspace_id, reservation_id, reference_id, ledger, estimated_amount, actual_amount,"
          + " released_amount, currency, outcome, created_at";

  private final JdbcClient jdbc;

  public JdbcReconciliationRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public ReconciliationEntry append(ReconciliationEntry entry) {
    jdbc.sql(
            "INSERT INTO reconciliation_entries (id, workspace_id, reservation_id, reference_id,"
                + " ledger, estimated_amount, actual_amount, released_amount, currency, outcome,"
                + " created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz)")
        .params(
            entry.id(),
            entry.workspaceId(),
            entry.reservationId(),
            entry.referenceId(),
            entry.ledger().name(),
            entry.estimatedAmount(),
            entry.actualAmount(),
            entry.releasedAmount(),
            entry.currency(),
            entry.outcome().name(),
            JsonCodec.toDb(entry.createdAt()))
        .update();
    return entry;
  }

  @Override
  public List<ReconciliationEntry> listByWorkspace(UUID workspaceId, int limit) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM reconciliation_entries WHERE workspace_id = ?"
                + " ORDER BY created_at DESC, id LIMIT ?")
        .params(workspaceId, Math.max(1, limit))
        .query(this::map)
        .list();
  }

  private ReconciliationEntry map(ResultSet rs, int rowNum) throws SQLException {
    return new ReconciliationEntry(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getObject("reservation_id", UUID.class),
        rs.getObject("reference_id", UUID.class),
        BillingLedger.valueOf(rs.getString("ledger")),
        rs.getBigDecimal("estimated_amount"),
        rs.getBigDecimal("actual_amount"),
        rs.getBigDecimal("released_amount"),
        rs.getString("currency"),
        ReconciliationOutcome.valueOf(rs.getString("outcome")),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
