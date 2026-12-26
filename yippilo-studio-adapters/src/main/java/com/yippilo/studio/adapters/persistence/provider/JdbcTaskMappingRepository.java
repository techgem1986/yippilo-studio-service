package com.yippilo.studio.adapters.persistence.provider;

import com.yippilo.studio.application.provider.port.TaskMappingRepository;
import com.yippilo.studio.domain.provider.TaskMapping;
import com.yippilo.studio.domain.provider.TaskType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTaskMappingRepository implements TaskMappingRepository {

  private final JdbcClient jdbc;

  public JdbcTaskMappingRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<TaskMapping> listAll(UUID workspaceId) {
    return jdbc.sql(
            "SELECT task, model_id, fallback_model_id, timeout_seconds, max_retries"
                + " FROM task_model_mappings WHERE workspace_id = ? ORDER BY task")
        .param(workspaceId)
        .query(this::map)
        .list();
  }

  @Override
  public Optional<TaskMapping> findByTask(UUID workspaceId, String task) {
    return jdbc.sql(
            "SELECT task, model_id, fallback_model_id, timeout_seconds, max_retries"
                + " FROM task_model_mappings WHERE workspace_id = ? AND task = ?")
        .param(workspaceId)
        .param(task)
        .query(this::map)
        .optional();
  }

  @Override
  public void upsert(UUID workspaceId, TaskMapping mapping) {
    jdbc.sql(
            "INSERT INTO task_model_mappings (workspace_id, task, model_id, fallback_model_id, timeout_seconds,"
                + " max_retries, updated_at) VALUES (?, ?, ?, ?, ?, ?, now())"
                + " ON CONFLICT (workspace_id, task) DO UPDATE SET model_id = EXCLUDED.model_id,"
                + " fallback_model_id = EXCLUDED.fallback_model_id,"
                + " timeout_seconds = EXCLUDED.timeout_seconds, max_retries = EXCLUDED.max_retries,"
                + " updated_at = now()")
        .params(
            workspaceId,
            mapping.task().name(),
            mapping.modelId(),
            mapping.fallbackModelId(),
            mapping.timeoutSeconds(),
            mapping.maxRetries())
        .update();
  }

  @Override
  public boolean existsOutsideWorkspaceForProvider(UUID providerId, UUID workspaceId) {
    return Boolean.TRUE.equals(
        jdbc.sql(
                "SELECT EXISTS (SELECT 1 FROM task_model_mappings m"
                    + " LEFT JOIN provider_models primary_model ON primary_model.id = m.model_id"
                    + " LEFT JOIN provider_models fallback_model ON fallback_model.id = m.fallback_model_id"
                    + " WHERE m.workspace_id <> ?"
                    + " AND (primary_model.provider_id = ? OR fallback_model.provider_id = ?))")
            .params(workspaceId, providerId, providerId)
            .query(Boolean.class)
            .single());
  }

  @Override
  public int clearForWorkspaceAndProvider(UUID workspaceId, UUID providerId) {
    return jdbc.sql(
            "UPDATE task_model_mappings m"
                + " SET model_id = NULL, fallback_model_id = NULL, updated_at = now()"
                + " WHERE m.workspace_id = ?"
                + " AND EXISTS ("
                + " SELECT 1 FROM provider_models pm"
                + " WHERE pm.provider_id = ?"
                + " AND (pm.id = m.model_id OR pm.id = m.fallback_model_id)"
                + ")")
        .params(workspaceId, providerId)
        .update();
  }

  private TaskMapping map(ResultSet rs, int rowNum) throws SQLException {
    UUID modelId = rs.getObject("model_id", UUID.class);
    UUID fallbackId = rs.getObject("fallback_model_id", UUID.class);
    return new TaskMapping(
        TaskType.valueOf(rs.getString("task")),
        null,
        modelId,
        fallbackId,
        rs.getInt("timeout_seconds"),
        rs.getInt("max_retries"));
  }
}
