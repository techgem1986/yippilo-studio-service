package com.yippilo.studio.adapters.persistence.jobs;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.jobs.port.BackgroundJobRepository;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.jobs.JobStatus;
import com.yippilo.studio.domain.shared.PageResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcBackgroundJobRepository implements BackgroundJobRepository {

  private static final String COLUMNS =
      "id, workspace_id, job_type, queue, status, progress, entity_id, idempotency_key, message,"
          + " error_detail, attempts, created_at, updated_at";

  private final JdbcClient jdbc;

  public JdbcBackgroundJobRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<BackgroundJob> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM background_jobs WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<BackgroundJob> findByIdempotencyKey(String idempotencyKey) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM background_jobs WHERE idempotency_key = ?")
        .param(idempotencyKey)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<BackgroundJob> insertIfAbsent(BackgroundJob job) {
    int inserted =
        jdbc.sql(
                "INSERT INTO background_jobs (id, workspace_id, job_type, queue, status, progress,"
                    + " entity_id, idempotency_key, message, error_detail, attempts, created_at,"
                    + " updated_at) VALUES (?, ?, ?, ?, ?, ?, ?::uuid, ?, ?, ?, ?,"
                    + " ?::timestamptz, ?::timestamptz) ON CONFLICT (idempotency_key) DO NOTHING")
            .params(
                job.id(),
                job.workspaceId(),
                job.jobType(),
                job.queue(),
                job.status().name(),
                job.progress(),
                job.entityId(),
                job.idempotencyKey(),
                job.message(),
                job.errorDetail(),
                job.attempts(),
                JsonCodec.toDb(job.createdAt()),
                JsonCodec.toDb(job.updatedAt()))
            .update();
    if (inserted == 0) {
      return findByIdempotencyKey(job.idempotencyKey());
    }
    return Optional.empty();
  }

  @Override
  public boolean claimForRun(UUID id, Instant now) {
    return jdbc.sql(
                "UPDATE background_jobs SET status = 'RUNNING', attempts = attempts + 1,"
                    + " progress = 10, error_detail = NULL, message = NULL, updated_at = ?::timestamptz"
                    + " WHERE id = ? AND status IN ('QUEUED', 'FAILED')")
            .params(JsonCodec.toDb(now), id)
            .update()
        > 0;
  }

  @Override
  public boolean requeueForRun(UUID id, Instant now) {
    return jdbc.sql(
                "UPDATE background_jobs SET status = 'QUEUED', progress = 0,"
                    + " error_detail = NULL, message = NULL, updated_at = ?::timestamptz"
                    + " WHERE id = ? AND status = 'FAILED'")
            .params(JsonCodec.toDb(now), id)
            .update()
        > 0;
  }

  @Override
  public boolean updateProgress(UUID id, int progress, String message, Instant now) {
    return jdbc.sql(
                "UPDATE background_jobs SET progress = ?, message = ?, updated_at = ?::timestamptz"
                    + " WHERE id = ?")
            .params(progress, message, JsonCodec.toDb(now), id)
            .update()
        > 0;
  }

  @Override
  public boolean succeed(UUID id, UUID entityId, String message, Instant now) {
    return jdbc.sql(
                "UPDATE background_jobs SET status = 'SUCCEEDED', progress = 100,"
                    + " entity_id = COALESCE(?::uuid, entity_id), message = ?, error_detail = NULL,"
                    + " updated_at = ?::timestamptz WHERE id = ?")
            .params(entityId, message, JsonCodec.toDb(now), id)
            .update()
        > 0;
  }

  @Override
  public boolean fail(UUID id, String errorDetail, Instant now) {
    String truncated =
        errorDetail == null
            ? null
            : errorDetail.length() > 1000 ? errorDetail.substring(0, 1000) : errorDetail;
    return jdbc.sql(
                "UPDATE background_jobs SET status = 'FAILED', error_detail = ?,"
                    + " updated_at = ?::timestamptz WHERE id = ?")
            .params(truncated, JsonCodec.toDb(now), id)
            .update()
        > 0;
  }

  @Override
  public PageResult<BackgroundJob> listByWorkspace(
      UUID workspaceId, String status, String jobType, int page, int size) {
    StringBuilder where = new StringBuilder(" WHERE workspace_id = ?");
    List<Object> filters = new ArrayList<>();
    filters.add(workspaceId);
    if (status != null) {
      where.append(" AND status = ?");
      filters.add(status);
    }
    if (jobType != null) {
      where.append(" AND job_type = ?");
      filters.add(jobType);
    }
    Long total =
        jdbc.sql("SELECT COUNT(*) FROM background_jobs" + where)
            .params(filters.toArray())
            .query(Long.class)
            .single();
    List<Object> pageParams = new ArrayList<>(filters);
    pageParams.add(size);
    pageParams.add((long) page * size);
    List<BackgroundJob> items =
        jdbc.sql(
                "SELECT "
                    + COLUMNS
                    + " FROM background_jobs"
                    + where
                    + " ORDER BY created_at DESC, id LIMIT ? OFFSET ?")
            .params(pageParams.toArray())
            .query(this::map)
            .list();
    return new PageResult<>(items, page, size, total == null ? 0 : total);
  }

  @Override
  public int failStaleRunning(Instant olderThan, String errorDetail, Instant now) {
    String truncated =
        errorDetail == null
            ? null
            : errorDetail.length() > 1000 ? errorDetail.substring(0, 1000) : errorDetail;
    return jdbc.sql(
            "UPDATE background_jobs SET status = 'FAILED', error_detail = ?,"
                + " updated_at = ?::timestamptz"
                + " WHERE status = 'RUNNING' AND updated_at < ?::timestamptz")
        .params(truncated, JsonCodec.toDb(now), JsonCodec.toDb(olderThan))
        .update();
  }

  @Override
  public boolean updateEntityId(UUID id, UUID entityId, Instant now) {
    return jdbc.sql(
                "UPDATE background_jobs SET entity_id = ?::uuid, updated_at = ?::timestamptz"
                    + " WHERE id = ?")
            .params(entityId, JsonCodec.toDb(now), id)
            .update()
        > 0;
  }

  private BackgroundJob map(ResultSet rs, int rowNum) throws SQLException {
    return new BackgroundJob(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getString("job_type"),
        rs.getString("queue"),
        JobStatus.valueOf(rs.getString("status")),
        rs.getInt("progress"),
        rs.getObject("entity_id", UUID.class),
        rs.getString("idempotency_key"),
        rs.getString("message"),
        rs.getString("error_detail"),
        rs.getInt("attempts"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
