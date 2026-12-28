package com.yippilo.studio.adapters.persistence.social;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.social.port.PublishingAttemptRepository;
import com.yippilo.studio.domain.social.PublishingAttempt;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPublishingAttemptRepository implements PublishingAttemptRepository {

  private static final String COLUMNS =
      "id, job_id, attempt_number, status, external_post_id, detail, started_at, finished_at";

  private final JdbcClient jdbc;

  public JdbcPublishingAttemptRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(PublishingAttempt attempt) {
    jdbc.sql(
            "INSERT INTO publishing_attempts (id, job_id, attempt_number, status,"
                + " external_post_id, detail, started_at, finished_at) VALUES (?, ?, ?, ?, ?, ?,"
                + " ?::timestamptz, ?::timestamptz)")
        .params(
            attempt.id(),
            attempt.jobId(),
            attempt.attemptNumber(),
            attempt.status(),
            attempt.externalPostId(),
            attempt.detail() == null
                ? null
                : attempt.detail().length() > 1000
                    ? attempt.detail().substring(0, 1000)
                    : attempt.detail(),
            JsonCodec.toDb(attempt.startedAt()),
            JsonCodec.toDb(attempt.finishedAt()))
        .update();
  }

  @Override
  public void complete(
      UUID attemptId, String status, String externalPostId, String detail, Instant finishedAt) {
    jdbc.sql(
            "UPDATE publishing_attempts SET status = ?, external_post_id = ?, detail = ?,"
                + " finished_at = ?::timestamptz WHERE id = ?")
        .params(
            status,
            externalPostId,
            detail == null ? null : detail.length() > 1000 ? detail.substring(0, 1000) : detail,
            JsonCodec.toDb(finishedAt),
            attemptId)
        .update();
  }

  @Override
  public List<PublishingAttempt> listByJob(UUID jobId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM publishing_attempts WHERE job_id = ? ORDER BY attempt_number, started_at")
        .param(jobId)
        .query(this::map)
        .list();
  }

  private PublishingAttempt map(ResultSet rs, int rowNum) throws SQLException {
    return new PublishingAttempt(
        rs.getObject("id", UUID.class),
        rs.getObject("job_id", UUID.class),
        rs.getInt("attempt_number"),
        rs.getString("status"),
        rs.getString("external_post_id"),
        rs.getString("detail"),
        JsonCodec.toInstant(rs.getObject("started_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("finished_at", OffsetDateTime.class)));
  }
}
