package com.yippilo.studio.adapters.persistence;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import java.time.Clock;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Append-only audit log writer (never stores secrets; callers pass non-sensitive detail). */
@Component
public class JdbcAuditAdapter implements AuditPort {

  private final JdbcClient jdbc;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final JsonCodec json = new JsonCodec();

  public JdbcAuditAdapter(JdbcClient jdbc, IdGenerator idGenerator, Clock clock) {
    this.jdbc = jdbc;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  @Override
  public void record(AuditEntry entry) {
    Instant now = clock.instant();
    jdbc.sql(
            "INSERT INTO audit_logs (id, workspace_id, actor_user_id, action, entity_type,"
                + " entity_id, detail, created_at) VALUES (?, ?::uuid, ?::uuid, ?, ?, ?, ?::jsonb,"
                + " ?::timestamptz)")
        .params(
            idGenerator.nextId(),
            entry.workspaceId(),
            entry.actorUserId(),
            entry.action(),
            entry.entityType(),
            entry.entityId(),
            json.write(entry.detail()),
            JsonCodec.toDb(now))
        .update();
  }
}
