package com.yippilo.studio.adapters.persistence.video;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.video.port.VideoLibraryRepository;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** JDBC read model for the Video Library (video projects + renders + publishing targets). */
@Repository
public class JdbcVideoLibraryRepository implements VideoLibraryRepository {

  private final JdbcClient jdbc;

  public JdbcVideoLibraryRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<VideoRow> listVideos(UUID userId, int limit) {
    return jdbc.sql(
            "SELECT p.id, p.title, p.production_status, p.aspect_ratio, p.created_at, p.updated_at,"
                + " COALESCE("
                + "  (SELECT r.duration_seconds FROM video_renders r WHERE r.project_id = p.id"
                + "     AND r.status = 'SUCCEEDED' ORDER BY r.version DESC LIMIT 1),"
                + "  (SELECT COALESCE(SUM(s.duration_seconds), 0) FROM video_scenes s"
                + "     WHERE s.project_id = p.id)"
                + " ) AS duration_seconds,"
                + " EXISTS (SELECT 1 FROM video_renders r WHERE r.project_id = p.id"
                + "   AND r.status = 'SUCCEEDED' AND r.output_object_key IS NOT NULL) AS has_preview,"
                + " EXISTS (SELECT 1 FROM video_renders r WHERE r.project_id = p.id"
                + "   AND r.status = 'SUCCEEDED' AND r.thumbnail_object_key IS NOT NULL) AS has_thumbnail,"
                + " (SELECT r.failed_reason FROM video_renders r WHERE r.project_id = p.id"
                + "   AND r.status = 'FAILED' ORDER BY r.version DESC LIMIT 1) AS render_failure"
                + " FROM video_projects p WHERE p.user_id = ?"
                + " ORDER BY p.updated_at DESC, p.id LIMIT ?")
        .params(userId, limit)
        .query(this::mapVideo)
        .list();
  }

  @Override
  public List<PublishTargetRow> listPublishTargets(UUID userId, List<UUID> videoProjectIds) {
    if (videoProjectIds == null || videoProjectIds.isEmpty()) {
      return List.of();
    }
    List<UUID> ids = videoProjectIds.stream().distinct().toList();
    String placeholders = String.join(", ", Collections.nCopies(ids.size(), "?"));
    List<Object> params = new ArrayList<>();
    params.add(userId);
    params.addAll(ids);
    return jdbc.sql(
            "SELECT j.id, j.video_project_id, j.platform, j.social_account_id, a.account_name,"
                + " j.status, j.approval_status, j.last_error, j.published_at, j.external_post_id,"
                + " j.retry_count, j.scheduled_at"
                + " FROM publishing_jobs j LEFT JOIN social_accounts a ON a.id = j.social_account_id"
                + " WHERE j.user_id = ? AND j.video_project_id IN ("
                + placeholders
                + ")"
                + " ORDER BY j.created_at, j.id")
        .params(params)
        .query(this::mapTarget)
        .list();
  }

  private VideoRow mapVideo(ResultSet rs, int rowNum) throws SQLException {
    BigDecimal duration = rs.getBigDecimal("duration_seconds");
    return new VideoRow(
        rs.getObject("id", UUID.class),
        rs.getString("title"),
        rs.getString("production_status"),
        rs.getString("aspect_ratio"),
        duration == null ? null : duration.doubleValue(),
        rs.getBoolean("has_preview"),
        rs.getBoolean("has_thumbnail"),
        rs.getString("render_failure"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }

  private PublishTargetRow mapTarget(ResultSet rs, int rowNum) throws SQLException {
    return new PublishTargetRow(
        rs.getObject("id", UUID.class),
        rs.getObject("video_project_id", UUID.class),
        rs.getString("platform"),
        rs.getObject("social_account_id", UUID.class),
        rs.getString("account_name"),
        rs.getString("status"),
        rs.getString("approval_status"),
        rs.getString("last_error"),
        JsonCodec.toInstant(rs.getObject("published_at", OffsetDateTime.class)),
        rs.getString("external_post_id"),
        rs.getInt("retry_count"),
        JsonCodec.toInstant(rs.getObject("scheduled_at", OffsetDateTime.class)));
  }
}
