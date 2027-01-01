package com.yippilo.studio.adapters.persistence.video;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.Branding;
import com.yippilo.studio.domain.video.SubtitleStyle;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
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
public class JdbcVideoProjectRepository implements VideoProjectRepository {

  private static final String COLUMNS =
      "id, user_id, series_id, script_id, title, production_status, aspect_ratio, resolution,"
          + " fps, manifest_revision, music_track_id, narration_track_id, subtitle_style,"
          + " caption_style, brand_watermark, created_by, created_at, updated_at,"
          + " branding_enabled, brand_name, brand_logo_asset_id, brand_intro_enabled";

  private final JdbcClient jdbc;

  public JdbcVideoProjectRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(VideoProject project) {
    jdbc.sql(
            "INSERT INTO video_projects (id, user_id, series_id, script_id, title,"
                + " production_status, aspect_ratio, resolution, fps, manifest_revision,"
                + " music_track_id, narration_track_id, subtitle_style, caption_style,"
                + " brand_watermark, created_by, created_at, updated_at,"
                + " branding_enabled, brand_name, brand_logo_asset_id, brand_intro_enabled)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz,"
                + " ?::timestamptz, ?, ?, ?::uuid, ?)")
        .params(
            project.id(),
            project.userId(),
            project.seriesId(),
            project.scriptId(),
            project.title(),
            project.productionStatus().name(),
            project.aspectRatio().value(),
            project.resolution().label(),
            project.fps(),
            project.manifestRevision(),
            project.musicTrackId(),
            project.narrationTrackId(),
            project.subtitleStyle().name(),
            project.captionStyle(),
            project.brandWatermark(),
            project.createdBy(),
            JsonCodec.toDb(project.createdAt()),
            JsonCodec.toDb(project.updatedAt()),
            project.branding().enabled(),
            project.branding().name(),
            project.branding().logoAssetId(),
            project.branding().opensWithWelcomeFrame())
        .update();
  }

  @Override
  public void update(VideoProject project) {
    jdbc.sql(
            "UPDATE video_projects SET title = ?, production_status = ?, aspect_ratio = ?,"
                + " resolution = ?, fps = ?, manifest_revision = ?, music_track_id = ?,"
                + " narration_track_id = ?, subtitle_style = ?, caption_style = ?,"
                + " brand_watermark = ?, updated_at = ?::timestamptz,"
                + " branding_enabled = ?, brand_name = ?, brand_logo_asset_id = ?::uuid,"
                + " brand_intro_enabled = ?"
                + " WHERE id = ?")
        .params(
            project.title(),
            project.productionStatus().name(),
            project.aspectRatio().value(),
            project.resolution().label(),
            project.fps(),
            project.manifestRevision(),
            project.musicTrackId(),
            project.narrationTrackId(),
            project.subtitleStyle().name(),
            project.captionStyle(),
            project.brandWatermark(),
            JsonCodec.toDb(project.updatedAt()),
            project.branding().enabled(),
            project.branding().name(),
            project.branding().logoAssetId(),
            project.branding().opensWithWelcomeFrame(),
            project.id())
        .update();
  }

  @Override
  public Optional<VideoProject> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM video_projects WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<VideoProject> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM video_projects WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public List<VideoProject> listByUser(UUID userId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM video_projects WHERE user_id = ? ORDER BY updated_at DESC, id")
        .param(userId)
        .query(this::map)
        .list();
  }

  @Override
  public boolean deleteById(UUID id) {
    return jdbc.sql("DELETE FROM video_projects WHERE id = ?").param(id).update() > 0;
  }

  private VideoProject map(ResultSet rs, int rowNum) throws SQLException {
    return new VideoProject(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getObject("series_id", UUID.class),
        rs.getObject("script_id", UUID.class),
        rs.getString("title"),
        VideoProductionStatus.valueOf(rs.getString("production_status")),
        AspectRatio.parse(rs.getString("aspect_ratio")),
        VideoResolution.parse(rs.getString("resolution")),
        rs.getInt("fps"),
        rs.getInt("manifest_revision"),
        rs.getObject("music_track_id", UUID.class),
        rs.getObject("narration_track_id", UUID.class),
        SubtitleStyle.valueOf(rs.getString("subtitle_style")),
        rs.getString("caption_style"),
        rs.getBoolean("brand_watermark"),
        rs.getObject("created_by", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)),
        new Branding(
            rs.getBoolean("branding_enabled"),
            rs.getString("brand_name"),
            rs.getObject("brand_logo_asset_id", UUID.class),
            rs.getBoolean("brand_intro_enabled")));
  }
}
