package com.yippilo.studio.adapters.persistence.social;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.social.port.EngagementRepository;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.domain.social.EngagementSnapshot;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcEngagementRepository implements EngagementRepository {

  private final JdbcClient jdbc;
  private final PublishingJobRepository jobRepository;

  public JdbcEngagementRepository(JdbcClient jdbc, PublishingJobRepository jobRepository) {
    this.jdbc = jdbc;
    this.jobRepository = jobRepository;
  }

  @Override
  public void insert(EngagementSnapshot snapshot) {
    jdbc.sql(
            "INSERT INTO engagement_snapshots (id, workspace_id, job_id, platform, views,"
                + " watch_minutes, likes, comments, shares, captured_at) VALUES (?, ?, ?, ?, ?, ?,"
                + " ?, ?, ?, ?::timestamptz)")
        .params(
            snapshot.id(),
            snapshot.workspaceId(),
            snapshot.jobId(),
            snapshot.platform().name(),
            snapshot.views(),
            snapshot.watchMinutes(),
            snapshot.likes(),
            snapshot.comments(),
            snapshot.shares(),
            JsonCodec.toDb(snapshot.capturedAt()))
        .update();
  }

  @Override
  public Optional<EngagementSnapshot> findLatestForJob(UUID jobId) {
    return jdbc.sql(
            "SELECT id, workspace_id, job_id, platform, views, watch_minutes, likes, comments,"
                + " shares, captured_at FROM engagement_snapshots WHERE job_id = ?"
                + " ORDER BY captured_at DESC LIMIT 1")
        .param(jobId)
        .query(this::map)
        .optional();
  }

  @Override
  public List<EngagementSnapshot> listByWorkspace(UUID workspaceId, int limit) {
    return jdbc.sql(
            "SELECT id, workspace_id, job_id, platform, views, watch_minutes, likes, comments,"
                + " shares, captured_at FROM engagement_snapshots WHERE workspace_id = ?"
                + " ORDER BY captured_at DESC LIMIT ?")
        .params(workspaceId, Math.max(1, limit))
        .query(this::map)
        .list();
  }

  @Override
  public List<PublishingJob> listPublishedByWorkspace(UUID workspaceId) {
    return jdbc
        .sql(
            "SELECT id, workspace_id, video_project_id, social_account_id FROM publishing_jobs"
                + " WHERE workspace_id = ? AND status = 'PUBLISHED' ORDER BY published_at DESC")
        .param(workspaceId)
        .query((rs, rowNum) -> jobRepository.findById(rs.getObject("id", UUID.class)).orElse(null))
        .list()
        .stream()
        .filter(java.util.Objects::nonNull)
        .toList();
  }

  private EngagementSnapshot map(ResultSet rs, int rowNum) throws SQLException {
    return new EngagementSnapshot(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getObject("job_id", UUID.class),
        SocialPlatform.valueOf(rs.getString("platform")),
        rs.getObject("views", Long.class),
        rs.getBigDecimal("watch_minutes"),
        rs.getObject("likes", Long.class),
        rs.getObject("comments", Long.class),
        rs.getObject("shares", Long.class),
        JsonCodec.toInstant(rs.getObject("captured_at", OffsetDateTime.class)));
  }
}
