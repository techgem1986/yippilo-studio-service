package com.yippilo.studio.adapters.persistence.video;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.video.port.VideoSceneRepository;
import com.yippilo.studio.domain.video.MotionEffect;
import com.yippilo.studio.domain.video.TransitionKind;
import com.yippilo.studio.domain.video.VideoScene;
import com.yippilo.studio.domain.video.VisualType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcVideoSceneRepository implements VideoSceneRepository {

  private static final String COLUMNS =
      "id, project_id, scene_number, visual_type, asset_id, duration_seconds, motion_effect,"
          + " transition, narration, subtitle, created_at, updated_at";

  private final JdbcClient jdbc;

  public JdbcVideoSceneRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(VideoScene scene) {
    jdbc.sql(
            "INSERT INTO video_scenes (id, project_id, scene_number, visual_type, asset_id,"
                + " duration_seconds, motion_effect, transition, narration, subtitle, created_at,"
                + " updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz,"
                + " ?::timestamptz)")
        .params(
            scene.id(),
            scene.projectId(),
            scene.sceneNumber(),
            scene.visualType().name(),
            scene.assetId(),
            scene.durationSeconds(),
            scene.motionEffect().name(),
            scene.transition().name(),
            scene.narration(),
            scene.subtitle(),
            JsonCodec.toDb(scene.createdAt()),
            JsonCodec.toDb(scene.updatedAt()))
        .update();
  }

  @Override
  public void update(VideoScene scene) {
    jdbc.sql(
            "UPDATE video_scenes SET scene_number = ?, visual_type = ?, asset_id = ?,"
                + " duration_seconds = ?, motion_effect = ?, transition = ?, narration = ?,"
                + " subtitle = ?, updated_at = ?::timestamptz WHERE id = ?")
        .params(
            scene.sceneNumber(),
            scene.visualType().name(),
            scene.assetId(),
            scene.durationSeconds(),
            scene.motionEffect().name(),
            scene.transition().name(),
            scene.narration(),
            scene.subtitle(),
            JsonCodec.toDb(scene.updatedAt()),
            scene.id())
        .update();
  }

  @Override
  public void deleteById(UUID id) {
    jdbc.sql("DELETE FROM video_scenes WHERE id = ?").param(id).update();
  }

  @Override
  public Optional<VideoScene> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM video_scenes WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public List<VideoScene> listByProject(UUID projectId) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM video_scenes WHERE project_id = ? ORDER BY scene_number")
        .param(projectId)
        .query(this::map)
        .list();
  }

  @Override
  public int maxSceneNumber(UUID projectId) {
    Integer max =
        jdbc.sql("SELECT COALESCE(MAX(scene_number), 0) FROM video_scenes WHERE project_id = ?")
            .param(projectId)
            .query(Integer.class)
            .single();
    return max == null ? 0 : max;
  }

  private VideoScene map(ResultSet rs, int rowNum) throws SQLException {
    return new VideoScene(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getInt("scene_number"),
        VisualType.valueOf(rs.getString("visual_type")),
        rs.getObject("asset_id", UUID.class),
        rs.getBigDecimal("duration_seconds"),
        MotionEffect.valueOf(rs.getString("motion_effect")),
        TransitionKind.valueOf(rs.getString("transition")),
        rs.getString("narration"),
        rs.getString("subtitle"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
