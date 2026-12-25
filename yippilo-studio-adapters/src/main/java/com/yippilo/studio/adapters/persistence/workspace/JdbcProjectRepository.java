package com.yippilo.studio.adapters.persistence.workspace;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.workspace.port.ProjectRepository;
import com.yippilo.studio.domain.workspace.Project;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcProjectRepository implements ProjectRepository {

  private final JdbcClient jdbc;

  public JdbcProjectRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Project> findById(UUID id) {
    return jdbc.sql("SELECT id, workspace_id, name, created_at FROM projects WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public List<Project> listByWorkspace(UUID workspaceId) {
    return jdbc.sql(
            "SELECT id, workspace_id, name, created_at FROM projects WHERE workspace_id = ?"
                + " ORDER BY created_at, id")
        .param(workspaceId)
        .query(this::map)
        .list();
  }

  @Override
  public void insert(Project project) {
    jdbc.sql(
            "INSERT INTO projects (id, workspace_id, name, created_at) VALUES (?, ?, ?, ?::timestamptz)")
        .params(
            project.id(),
            project.workspaceId(),
            project.name(),
            JsonCodec.toDb(project.createdAt()))
        .update();
  }

  @Override
  public void update(Project project) {
    jdbc.sql("UPDATE projects SET name = ? WHERE id = ?")
        .params(project.name(), project.id())
        .update();
  }

  @Override
  public boolean deleteById(UUID id) {
    return jdbc.sql("DELETE FROM projects WHERE id = ?").param(id).update() > 0;
  }

  @Override
  public boolean existsByWorkspaceAndName(UUID workspaceId, String name) {
    return Boolean.TRUE.equals(
        jdbc.sql(
                "SELECT EXISTS (SELECT 1 FROM projects WHERE workspace_id = ?"
                    + " AND lower(name) = lower(?))")
            .params(workspaceId, name)
            .query(Boolean.class)
            .single());
  }

  private Project map(ResultSet rs, int rowNum) throws SQLException {
    return new Project(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getString("name"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
