package com.yippilo.studio.adapters.persistence.content;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.domain.content.ApprovalMode;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.Branding;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.SeriesBudget;
import com.yippilo.studio.domain.content.SeriesSchedule;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcContentSeriesRepository implements ContentSeriesRepository {

  private static final String SELECT =
      "SELECT s.id, s.user_id, s.name, s.niche_id, n.name AS niche_name, s.mode,"
          + " s.language, s.tone, s.audience, s.target_duration_seconds, s.aspect_ratio,"
          + " s.visual_style, s.narration_voice, s.background_music, s.caption_style,"
          + " s.visual_effects, s.automation_enabled, s.approval_mode,"
          + " s.schedule, s.budget, s.created_at, s.updated_at,"
          + " s.branding_enabled, s.brand_name, s.brand_logo_asset_id, s.brand_intro_enabled,"
          + " s.generate_music_when_no_preset"
          + " FROM content_series s LEFT JOIN niches n ON n.id = s.niche_id";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcContentSeriesRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(ContentSeries series) {
    jdbc.sql(
            "INSERT INTO content_series (id, user_id, name, niche_id, language,"
                + " tone, audience, target_duration_seconds, aspect_ratio, visual_style,"
                + " narration_voice, background_music, caption_style, visual_effects,"
                + " automation_enabled, approval_mode, schedule, budget,"
                + " created_at, updated_at, mode,"
                + " branding_enabled, brand_name, brand_logo_asset_id, brand_intro_enabled,"
                + " generate_music_when_no_preset)"
                + " VALUES (?, ?, ?, ?::uuid, ?, ?, ?, ?, ?, ?, ?,"
                + " ?::jsonb, ?, ?::jsonb, ?, ?, ?::jsonb, ?::jsonb, ?::timestamptz,"
                + " ?::timestamptz, ?, ?, ?, ?::uuid, ?, ?)")
        .params(
            series.id(),
            series.userId(),
            series.name(),
            series.nicheId(),
            series.language(),
            series.tone(),
            series.audience(),
            series.targetDurationSeconds(),
            series.aspectRatio().value(),
            series.visualStyle(),
            series.narrationVoice(),
            json.write(series.backgroundMusic()),
            series.captionStyle(),
            json.write(series.visualEffects()),
            series.automationEnabled(),
            series.approvalMode().name(),
            json.write(series.schedule().toMap()),
            json.write(series.budget().toMap()),
            JsonCodec.toDb(series.createdAt()),
            JsonCodec.toDb(series.updatedAt()),
            series.mode().name(),
            series.branding().enabled(),
            series.branding().name(),
            series.branding().logoAssetId(),
            series.branding().opensWithWelcomeFrame(),
            series.generateMusicWhenNoPreset())
        .update();
  }

  @Override
  public void update(ContentSeries series) {
    jdbc.sql(
            "UPDATE content_series SET name = ?, language = ?, tone = ?, audience = ?,"
                + " target_duration_seconds = ?, aspect_ratio = ?, visual_style = ?,"
                + " narration_voice = ?, background_music = ?::jsonb, caption_style = ?,"
                + " visual_effects = ?::jsonb, automation_enabled = ?, approval_mode = ?,"
                + " schedule = ?::jsonb, budget = ?::jsonb, updated_at = ?::timestamptz,"
                + " branding_enabled = ?, brand_name = ?, brand_logo_asset_id = ?::uuid,"
                + " brand_intro_enabled = ?"
                + " WHERE id = ?")
        .params(
            series.name(),
            series.language(),
            series.tone(),
            series.audience(),
            series.targetDurationSeconds(),
            series.aspectRatio().value(),
            series.visualStyle(),
            series.narrationVoice(),
            json.write(series.backgroundMusic()),
            series.captionStyle(),
            json.write(series.visualEffects()),
            series.automationEnabled(),
            series.approvalMode().name(),
            json.write(series.schedule().toMap()),
            json.write(series.budget().toMap()),
            JsonCodec.toDb(series.updatedAt()),
            series.branding().enabled(),
            series.branding().name(),
            series.branding().logoAssetId(),
            series.branding().opensWithWelcomeFrame(),
            series.id())
        .update();
  }

  @Override
  public Optional<ContentSeries> findById(UUID id) {
    return jdbc.sql(SELECT + " WHERE s.id = ?").param(id).query(this::map).optional();
  }

  @Override
  public Optional<ContentSeries> findByIdForUpdate(UUID id) {
    return jdbc.sql(SELECT + " WHERE s.id = ? FOR UPDATE OF s")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public List<ContentSeries> listByUser(UUID userId) {
    return jdbc.sql(SELECT + " WHERE s.user_id = ? ORDER BY s.created_at DESC, s.id")
        .param(userId)
        .query(this::map)
        .list();
  }

  @Override
  public List<ContentSeries> listByUserMode(
      UUID userId, com.yippilo.studio.domain.content.SeriesMode mode) {
    return jdbc.sql(SELECT + " WHERE s.user_id = ? AND s.mode = ? ORDER BY s.created_at DESC, s.id")
        .params(userId, mode.name())
        .query(this::map)
        .list();
  }

  @Override
  public boolean deleteById(UUID id) {
    return jdbc.sql("DELETE FROM content_series WHERE id = ?").param(id).update() > 0;
  }

  @Override
  public boolean existsByUserAndName(UUID userId, String name, UUID excludeId) {
    if (excludeId == null) {
      return Boolean.TRUE.equals(
          jdbc.sql(
                  "SELECT EXISTS (SELECT 1 FROM content_series WHERE user_id = ?"
                      + " AND lower(name) = lower(?))")
              .params(userId, name)
              .query(Boolean.class)
              .single());
    }
    return Boolean.TRUE.equals(
        jdbc.sql(
                "SELECT EXISTS (SELECT 1 FROM content_series WHERE user_id = ?"
                    + " AND lower(name) = lower(?) AND id <> ?)")
            .params(userId, name, excludeId)
            .query(Boolean.class)
            .single());
  }

  private ContentSeries map(ResultSet rs, int rowNum) throws SQLException {
    SeriesSchedule schedule = SeriesSchedule.fromMap(json.readMap(rs.getString("schedule")));
    SeriesBudget budget = SeriesBudget.fromMap(json.readMap(rs.getString("budget")));
    return new ContentSeries(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getString("name"),
        rs.getObject("niche_id", UUID.class),
        rs.getString("niche_name"),
        rs.getString("language"),
        rs.getString("tone"),
        rs.getString("audience"),
        rs.getInt("target_duration_seconds"),
        AspectRatio.parse(rs.getString("aspect_ratio")),
        rs.getString("visual_style"),
        rs.getString("narration_voice"),
        json.readStringList(rs.getString("background_music")),
        rs.getString("caption_style"),
        json.readStringList(rs.getString("visual_effects")),
        rs.getBoolean("automation_enabled"),
        ApprovalMode.parse(rs.getString("approval_mode")),
        schedule,
        budget,
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)),
        com.yippilo.studio.domain.content.SeriesMode.valueOf(rs.getString("mode")),
        new Branding(
            rs.getBoolean("branding_enabled"),
            rs.getString("brand_name"),
            rs.getObject("brand_logo_asset_id", UUID.class),
            rs.getBoolean("brand_intro_enabled")),
        rs.getBoolean("generate_music_when_no_preset"));
  }
}
