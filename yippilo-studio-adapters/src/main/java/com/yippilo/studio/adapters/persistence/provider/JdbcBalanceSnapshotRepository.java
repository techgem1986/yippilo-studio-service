package com.yippilo.studio.adapters.persistence.provider;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.provider.port.BalanceSnapshotRepository;
import com.yippilo.studio.domain.provider.ProviderBalanceSnapshot;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcBalanceSnapshotRepository implements BalanceSnapshotRepository {

  private final JdbcClient jdbc;

  public JdbcBalanceSnapshotRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(ProviderBalanceSnapshot snapshot) {
    Instant capturedAt = Instant.now();
    jdbc.sql(
            "INSERT INTO provider_balance_snapshots (id, workspace_id, provider_id, credential_id,"
                + " balance, unit, currency, detail, captured_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz)")
        .params(
            snapshot.id(),
            snapshot.workspaceId(),
            snapshot.providerId(),
            snapshot.credentialId(),
            snapshot.balance(),
            snapshot.unit(),
            snapshot.currency(),
            snapshot.detail(),
            JsonCodec.toDb(capturedAt))
        .update();
  }

  @Override
  public Optional<ProviderBalanceSnapshot> latest(UUID workspaceId, UUID providerId) {
    return jdbc.sql(
            "SELECT id, workspace_id, provider_id, credential_id, balance, unit, currency, detail"
                + " FROM provider_balance_snapshots WHERE workspace_id = ? AND provider_id = ?"
                + " ORDER BY captured_at DESC LIMIT 1")
        .params(workspaceId, providerId)
        .query(this::map)
        .optional();
  }

  @Override
  public List<ProviderBalanceSnapshot> listByWorkspaceProvider(UUID workspaceId, UUID providerId) {
    return jdbc.sql(
            "SELECT id, workspace_id, provider_id, credential_id, balance, unit, currency, detail"
                + " FROM provider_balance_snapshots WHERE workspace_id = ? AND provider_id = ?"
                + " ORDER BY captured_at DESC")
        .params(workspaceId, providerId)
        .query(this::map)
        .list();
  }

  private ProviderBalanceSnapshot map(ResultSet rs, int rowNum) throws SQLException {
    return new ProviderBalanceSnapshot(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getObject("provider_id", UUID.class),
        rs.getObject("credential_id", UUID.class),
        rs.getBigDecimal("balance"),
        rs.getString("unit"),
        rs.getString("currency"),
        rs.getString("detail"));
  }
}
