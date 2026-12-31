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

/** Platform task routing (one row per task, V020 dropped the per-workspace mapping). */
@Repository
public class JdbcTaskMappingRepository implements TaskMappingRepository {

  private final JdbcClient jdbc;

  public JdbcTaskMappingRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<TaskMapping> listAll() {
    return jdbc.sql(
            "SELECT task, model_id, fallback_model_id, timeout_seconds, max_retries"
                + " FROM task_model_mappings ORDER BY task")
        .query(this::map)
        .list();
  }

  @Override
  public Optional<TaskMapping> findByTask(String task) {
    return jdbc.sql(
            "SELECT task, model_id, fallback_model_id, timeout_seconds, max_retries"
                + " FROM task_model_mappings WHERE task = ?")
        .param(task)
        .query(this::map)
        .optional();
  }

  @Override
  public void upsert(TaskMapping mapping) {
    jdbc.sql(
            "INSERT INTO task_model_mappings (task, model_id, fallback_model_id, timeout_seconds,"
                + " max_retries, updated_at) VALUES (?, ?, ?, ?, ?, now())"
                + " ON CONFLICT (task) DO UPDATE SET model_id = EXCLUDED.model_id,"
                + " fallback_model_id = EXCLUDED.fallback_model_id,"
                + " timeout_seconds = EXCLUDED.timeout_seconds, max_retries = EXCLUDED.max_retries,"
                + " updated_at = now()")
        .params(
            mapping.task().name(),
            mapping.modelId(),
            mapping.fallbackModelId(),
            mapping.timeoutSeconds(),
            mapping.maxRetries())
        .update();
  }

  @Override
  public int clearForProvider(UUID providerId) {
    return jdbc.sql(
            "UPDATE task_model_mappings m"
                + " SET model_id = NULL, fallback_model_id = NULL, updated_at = now()"
                + " WHERE EXISTS ("
                + " SELECT 1 FROM provider_models pm"
                + " WHERE pm.provider_id = ?"
                + " AND (pm.id = m.model_id OR pm.id = m.fallback_model_id)"
                + ")")
        .param(providerId)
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
