package com.yippilo.studio.adapters.persistence.social;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.social.ApprovalStatus;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.PublishingStatus;
import com.yippilo.studio.domain.social.SocialPlatform;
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
public class JdbcPublishingJobRepository implements PublishingJobRepository {

  private static final String COLUMNS =
      "id, user_id, video_project_id, social_account_id, platform, scheduled_at, status,"
          + " approval_status, external_post_id, retry_count, last_error, caption, title, privacy,"
          + " idempotency_key, published_at, created_by, created_at, updated_at";

  private final JdbcClient jdbc;

  public JdbcPublishingJobRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(PublishingJob job) {
    jdbc.sql(
            "INSERT INTO publishing_jobs (id, user_id, video_project_id, social_account_id,"
                + " platform, scheduled_at, status, approval_status, external_post_id, retry_count,"
                + " last_error, caption, title, privacy, idempotency_key, published_at, created_by,"
                + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?::timestamptz, ?, ?, ?, ?, ?,"
                + " ?, ?, ?, ?, ?::timestamptz, ?, ?::timestamptz, ?::timestamptz)")
        .params(
            job.id(),
            job.userId(),
            job.videoProjectId(),
            job.socialAccountId(),
            job.platform().name(),
            JsonCodec.toDb(job.scheduledAt()),
            job.status().name(),
            job.approvalStatus().name(),
            job.externalPostId(),
            job.retryCount(),
            job.lastError(),
            job.caption(),
            job.title(),
            job.privacy(),
            job.idempotencyKey(),
            JsonCodec.toDb(job.publishedAt()),
            job.createdBy(),
            JsonCodec.toDb(job.createdAt()),
            JsonCodec.toDb(job.updatedAt()))
        .update();
  }

  @Override
  public void update(PublishingJob job) {
    jdbc.sql(
            "UPDATE publishing_jobs SET scheduled_at = ?::timestamptz, status = ?,"
                + " approval_status = ?, external_post_id = ?, retry_count = ?, last_error = ?,"
                + " caption = ?, title = ?, privacy = ?, published_at = ?::timestamptz,"
                + " updated_at = ?::timestamptz WHERE id = ?")
        .params(
            JsonCodec.toDb(job.scheduledAt()),
            job.status().name(),
            job.approvalStatus().name(),
            job.externalPostId(),
            job.retryCount(),
            job.lastError(),
            job.caption(),
            job.title(),
            job.privacy(),
            JsonCodec.toDb(job.publishedAt()),
            JsonCodec.toDb(job.updatedAt()),
            job.id())
        .update();
  }

  @Override
  public Optional<PublishingJob> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM publishing_jobs WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<PublishingJob> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM publishing_jobs WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<String> uploadOutcome(UUID id) {
    return jdbc.sql("SELECT upload_outcome FROM publishing_jobs"
            + " WHERE id = ? AND upload_outcome IS NOT NULL")
        .param(id)
        .query(String.class)
        .optional();
  }

  @Override
  public void updateUploadOutcome(UUID id, String outcome) {
    int updated = jdbc.sql("UPDATE publishing_jobs SET upload_outcome = ? WHERE id = ?")
        .params(outcome, id)
        .update();
    if (updated != 1) {
      throw new IllegalStateException("Publishing job not found: " + id);
    }
  }

  @Override
  public Optional<PublishingJob> findByIdempotencyKey(String idempotencyKey) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM publishing_jobs WHERE idempotency_key = ?")
        .param(idempotencyKey)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<PublishingJob> findActiveForProjectAndAccount(UUID projectId, UUID accountId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM publishing_jobs WHERE video_project_id = ? AND social_account_id = ?"
                + " AND status IN ('DRAFT', 'SCHEDULED', 'APPROVAL_REQUIRED', 'PUBLISHING')"
                + " ORDER BY created_at DESC LIMIT 1")
        .params(projectId, accountId)
        .query(this::map)
        .optional();
  }

  @Override
  public PageResult<PublishingJob> listByUser(UUID userId, String status, int page, int size) {
    StringBuilder where = new StringBuilder(" WHERE user_id = ?");
    List<Object> filters = new ArrayList<>();
    filters.add(userId);
    if (status != null) {
      where.append(" AND status = ?");
      filters.add(status);
    }
    Long total =
        jdbc.sql("SELECT COUNT(*) FROM publishing_jobs" + where)
            .params(filters.toArray())
            .query(Long.class)
            .single();
    List<Object> pageParams = new ArrayList<>(filters);
    pageParams.add(size);
    pageParams.add((long) page * size);
    List<PublishingJob> items =
        jdbc.sql(
                "SELECT "
                    + COLUMNS
                    + " FROM publishing_jobs"
                    + where
                    + " ORDER BY scheduled_at, id LIMIT ? OFFSET ?")
            .params(pageParams.toArray())
            .query(this::map)
            .list();
    return new PageResult<>(items, page, size, total == null ? 0 : total);
  }

  @Override
  public List<PublishingJob> listDue(Instant now) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM publishing_jobs WHERE status = 'SCHEDULED'"
                + " AND scheduled_at <= ?::timestamptz ORDER BY scheduled_at, id")
        .param(JsonCodec.toDb(now))
        .query(this::map)
        .list();
  }

  @Override
  public List<PublishingJob> listByAccount(UUID accountId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM publishing_jobs WHERE social_account_id = ?"
                + " ORDER BY scheduled_at DESC, id")
        .param(accountId)
        .query(this::map)
        .list();
  }

  @Override
  public int countByUserAndStatus(UUID userId, PublishingStatus status) {
    Integer count =
        jdbc.sql("SELECT COUNT(*) FROM publishing_jobs WHERE user_id = ? AND status = ?")
            .params(userId, status.name())
            .query(Integer.class)
            .single();
    return count == null ? 0 : count;
  }

  @Override
  public List<UUID> distinctUserIdsByStatus(PublishingStatus status) {
    return jdbc.sql("SELECT DISTINCT user_id FROM publishing_jobs WHERE status = ?")
        .param(status.name())
        .query(UUID.class)
        .list();
  }

  @Override
  public int maxAttemptNumber(UUID jobId) {
    Integer max =
        jdbc.sql(
                "SELECT COALESCE(MAX(attempt_number), 0) FROM publishing_attempts WHERE job_id = ?")
            .param(jobId)
            .query(Integer.class)
            .single();
    return max == null ? 0 : max;
  }

  private PublishingJob map(ResultSet rs, int rowNum) throws SQLException {
    return new PublishingJob(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getObject("video_project_id", UUID.class),
        rs.getObject("social_account_id", UUID.class),
        SocialPlatform.valueOf(rs.getString("platform")),
        JsonCodec.toInstant(rs.getObject("scheduled_at", OffsetDateTime.class)),
        PublishingStatus.valueOf(rs.getString("status")),
        ApprovalStatus.valueOf(rs.getString("approval_status")),
        rs.getString("external_post_id"),
        rs.getInt("retry_count"),
        rs.getString("last_error"),
        rs.getString("caption"),
        rs.getString("title"),
        rs.getString("privacy"),
        rs.getString("idempotency_key"),
        JsonCodec.toInstant(rs.getObject("published_at", OffsetDateTime.class)),
        rs.getObject("created_by", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
