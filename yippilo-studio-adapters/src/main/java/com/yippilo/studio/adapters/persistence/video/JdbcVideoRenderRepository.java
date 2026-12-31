package com.yippilo.studio.adapters.persistence.video;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.video.RenderQuality;
import com.yippilo.studio.domain.video.RenderStatus;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoResolution;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcVideoRenderRepository implements VideoRenderRepository {

  private static final String COLUMNS =
      "id, project_id, user_id, version, status, manifest_revision, quality, aspect_ratio,"
          + " resolution, fps, renderer, job_id, retried_from_render_id, output_object_key,"
          + " thumbnail_object_key, output_content_type, output_size_bytes, duration_seconds,"
          + " failed_reason, started_at, finished_at, created_by, created_at, quality_report";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcVideoRenderRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(VideoRender render) {
    jdbc.sql(
            "INSERT INTO video_renders (id, project_id, user_id, version, status,"
                + " manifest_revision, quality, aspect_ratio, resolution, fps, renderer, job_id,"
                + " retried_from_render_id, output_object_key, thumbnail_object_key,"
                + " output_content_type, output_size_bytes, duration_seconds, failed_reason,"
                + " started_at, finished_at, created_by, created_at, quality_report)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?,"
                + " ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz, ?,"
                + " ?::timestamptz, ?::jsonb)")
        .params(
            render.id(),
            render.projectId(),
            render.userId(),
            render.version(),
            render.status().name(),
            render.manifestRevision(),
            render.quality().name(),
            render.aspectRatio().value(),
            render.resolution().label(),
            render.fps(),
            render.renderer(),
            render.jobId(),
            render.retriedFromRenderId(),
            render.outputObjectKey(),
            render.thumbnailObjectKey(),
            render.outputContentType(),
            render.outputSizeBytes(),
            render.durationSeconds(),
            render.failedReason(),
            JsonCodec.toDb(render.startedAt()),
            JsonCodec.toDb(render.finishedAt()),
            render.createdBy(),
            JsonCodec.toDb(render.createdAt()),
            json.write(render.qualityReport()))
        .update();
  }

  @Override
  public void update(VideoRender render) {
    jdbc.sql(
            "UPDATE video_renders SET status = ?, output_object_key = ?,"
                + " thumbnail_object_key = ?, output_content_type = ?, output_size_bytes = ?,"
                + " duration_seconds = ?, failed_reason = ?, started_at = ?::timestamptz,"
                + " finished_at = ?::timestamptz, quality_report = ?::jsonb WHERE id = ?")
        .params(
            render.status().name(),
            render.outputObjectKey(),
            render.thumbnailObjectKey(),
            render.outputContentType(),
            render.outputSizeBytes(),
            render.durationSeconds(),
            render.failedReason(),
            JsonCodec.toDb(render.startedAt()),
            JsonCodec.toDb(render.finishedAt()),
            json.write(render.qualityReport()),
            render.id())
        .update();
  }

  @Override
  public Optional<VideoRender> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM video_renders WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<VideoRender> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM video_renders WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public List<VideoRender> listByProject(UUID projectId) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM video_renders WHERE project_id = ? ORDER BY version DESC")
        .param(projectId)
        .query(this::map)
        .list();
  }

  @Override
  public int maxVersion(UUID projectId) {
    Integer max =
        jdbc.sql("SELECT COALESCE(MAX(version), 0) FROM video_renders WHERE project_id = ?")
            .param(projectId)
            .query(Integer.class)
            .single();
    return max == null ? 0 : max;
  }

  @Override
  public Optional<VideoRender> findLatestSucceeded(UUID projectId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM video_renders WHERE project_id = ? AND status = 'SUCCEEDED'"
                + " ORDER BY version DESC LIMIT 1")
        .param(projectId)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<VideoRender> findLatestByJobId(UUID jobId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM video_renders WHERE job_id = ? ORDER BY version DESC LIMIT 1")
        .param(jobId)
        .query(this::map)
        .optional();
  }

  @Override
  public List<VideoRender> listUnfinished() {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM video_renders WHERE status IN ('QUEUED', 'RUNNING') ORDER BY created_at")
        .query(this::map)
        .list();
  }

  private VideoRender map(ResultSet rs, int rowNum) throws SQLException {
    return new VideoRender(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getInt("version"),
        RenderStatus.valueOf(rs.getString("status")),
        rs.getInt("manifest_revision"),
        RenderQuality.valueOf(rs.getString("quality")),
        AspectRatio.parse(rs.getString("aspect_ratio")),
        VideoResolution.parse(rs.getString("resolution")),
        rs.getInt("fps"),
        rs.getString("renderer"),
        rs.getObject("job_id", UUID.class),
        rs.getObject("retried_from_render_id", UUID.class),
        rs.getString("output_object_key"),
        rs.getString("thumbnail_object_key"),
        rs.getString("output_content_type"),
        rs.getObject("output_size_bytes", Long.class),
        rs.getBigDecimal("duration_seconds"),
        rs.getString("failed_reason"),
        JsonCodec.toInstant(rs.getObject("started_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("finished_at", OffsetDateTime.class)),
        rs.getObject("created_by", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        json.readMap(rs.getString("quality_report")));
  }
}
