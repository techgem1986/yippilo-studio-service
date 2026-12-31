package com.yippilo.studio.adapters.persistence;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.shared.port.AuditQueryPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read-only audit trail queries for the user activity feed (T069). */
@Repository
public class JdbcAuditQueryAdapter implements AuditQueryPort {

  private static final int MAX_LIMIT = 100;

  private final JdbcClient jdbc;

  public JdbcAuditQueryAdapter(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<ActivityEntry> recent(UUID userId, int limit) {
    return jdbc.sql(
            "SELECT id, action, entity_type, entity_id, created_at FROM audit_logs"
                + " WHERE user_id = ? ORDER BY created_at DESC, id LIMIT ?")
        .params(userId, Math.min(Math.max(1, limit), MAX_LIMIT))
        .query(this::map)
        .list();
  }

  private ActivityEntry map(ResultSet rs, int rowNum) throws SQLException {
    String action = rs.getString("action");
    String entityType = rs.getString("entity_type");
    String entityId = rs.getString("entity_id");
    String kind = entityType == null || entityType.isBlank() ? action : entityType;
    String message = entityId == null || entityId.isBlank() ? action : action + " · " + entityId;
    return new ActivityEntry(
        rs.getObject("id", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        kind,
        message);
  }
}
