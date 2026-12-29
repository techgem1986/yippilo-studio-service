package com.yippilo.studio.adapters.persistence.workspace;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.workspace.port.WorkspaceRepository;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcWorkspaceRepository implements WorkspaceRepository {

  private static final String COLUMNS =
      "w.id, w.name, w.workspace_type, w.owner_id, w.timezone, w.currency, w.created_at";

  private final JdbcClient jdbc;

  public JdbcWorkspaceRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Workspace> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM workspaces w WHERE w.id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<Workspace> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM workspaces w WHERE w.id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public PageResult<WorkspaceView> findForUser(UUID userId, int page, int size) {
    List<WorkspaceView> items =
        jdbc.sql(
                "SELECT "
                    + COLUMNS
                    + ", wm.role FROM workspaces w"
                    + " JOIN workspace_members wm ON wm.workspace_id = w.id"
                    + " WHERE wm.user_id = ? AND wm.status = 'ACTIVE'"
                    + " ORDER BY w.created_at, w.id LIMIT ? OFFSET ?")
            .params(userId, size, (long) page * size)
            .query(this::mapView)
            .list();
    Long total =
        jdbc.sql(
                "SELECT count(*) FROM workspaces w JOIN workspace_members wm"
                    + " ON wm.workspace_id = w.id WHERE wm.user_id = ? AND wm.status = 'ACTIVE'")
            .param(userId)
            .query(Long.class)
            .single();
    return new PageResult<>(items, page, size, total == null ? 0 : total);
  }

  @Override
  public void insert(Workspace workspace) {
    jdbc.sql(
            "INSERT INTO workspaces (id, name, workspace_type, owner_id, timezone, currency,"
                + " created_at) VALUES (?, ?, ?, ?, ?, ?, ?::timestamptz)")
        .params(
            workspace.id(),
            workspace.name(),
            workspace.type().name(),
            workspace.ownerId(),
            workspace.timezone(),
            workspace.currency(),
            JsonCodec.toDb(workspace.createdAt()))
        .update();
  }

  @Override
  public void update(Workspace workspace) {
    jdbc.sql("UPDATE workspaces SET name = ?, timezone = ?, currency = ? WHERE id = ?")
        .params(workspace.name(), workspace.timezone(), workspace.currency(), workspace.id())
        .update();
  }

  @Override
  public boolean deleteById(UUID id) {
    return jdbc.sql("DELETE FROM workspaces WHERE id = ?").param(id).update() > 0;
  }

  @Override
  public List<UUID> findAllIds() {
    return jdbc.sql("SELECT id FROM workspaces ORDER BY created_at, id")
        .query((rs, rowNum) -> rs.getObject("id", UUID.class))
        .list();
  }

  private Workspace map(ResultSet rs, int rowNum) throws SQLException {
    return new Workspace(
        rs.getObject("id", UUID.class),
        rs.getString("name"),
        WorkspaceType.valueOf(rs.getString("workspace_type")),
        rs.getObject("owner_id", UUID.class),
        rs.getString("timezone"),
        rs.getString("currency"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }

  private WorkspaceView mapView(ResultSet rs, int rowNum) throws SQLException {
    return new WorkspaceView(map(rs, rowNum), UserRole.valueOf(rs.getString("role")));
  }
}
