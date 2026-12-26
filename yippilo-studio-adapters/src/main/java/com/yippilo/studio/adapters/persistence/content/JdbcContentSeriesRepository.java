package com.yippilo.studio.adapters.persistence.content;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.domain.content.ApprovalMode;
import com.yippilo.studio.domain.content.AspectRatio;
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
      "SELECT s.id, s.workspace_id, s.project_id, s.name, s.niche_id, n.name AS niche_name,"
          + " s.language, s.tone, s.audience, s.target_duration_seconds, s.aspect_ratio,"
          + " s.visual_style, s.narration_voice, s.automation_enabled, s.approval_mode,"
          + " s.schedule, s.budget, s.created_at, s.updated_at"
          + " FROM content_series s LEFT JOIN niches n ON n.id = s.niche_id";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcContentSeriesRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(ContentSeries series) {
    jdbc.sql(
            "INSERT INTO content_series (id, workspace_id, project_id, name, niche_id, language,"
                + " tone, audience, target_duration_seconds, aspect_ratio, visual_style,"
                + " narration_voice, automation_enabled, approval_mode, schedule, budget,"
                + " created_at, updated_at) VALUES (?, ?, ?, ?, ?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                + " ?::jsonb, ?::jsonb, ?::timestamptz, ?::timestamptz)")
        .params(
            series.id(),
            series.workspaceId(),
            series.projectId(),
            series.name(),
            series.nicheId(),
            series.language(),
            series.tone(),
            series.audience(),
            series.targetDurationSeconds(),
            series.aspectRatio().value(),
            series.visualStyle(),
            series.narrationVoice(),
            series.automationEnabled(),
            series.approvalMode().name(),
            json.write(series.schedule().toMap()),
            json.write(series.budget().toMap()),
            JsonCodec.toDb(series.createdAt()),
            JsonCodec.toDb(series.updatedAt()))
        .update();
  }

  @Override
  public void update(ContentSeries series) {
    jdbc.sql(
            "UPDATE content_series SET name = ?, language = ?, tone = ?, audience = ?,"
                + " target_duration_seconds = ?, aspect_ratio = ?, visual_style = ?,"
                + " narration_voice = ?, automation_enabled = ?, approval_mode = ?,"
                + " schedule = ?::jsonb, budget = ?::jsonb, updated_at = ?::timestamptz"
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
            series.automationEnabled(),
            series.approvalMode().name(),
            json.write(series.schedule().toMap()),
            json.write(series.budget().toMap()),
            JsonCodec.toDb(series.updatedAt()),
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
  public List<ContentSeries> listByWorkspace(UUID workspaceId) {
    return jdbc.sql(SELECT + " WHERE s.workspace_id = ? ORDER BY s.created_at DESC, s.id")
        .param(workspaceId)
        .query(this::map)
        .list();
  }

  @Override
  public boolean deleteById(UUID id) {
    return jdbc.sql("DELETE FROM content_series WHERE id = ?").param(id).update() > 0;
  }

  @Override
  public boolean existsByWorkspaceAndName(UUID workspaceId, String name, UUID excludeId) {
    if (excludeId == null) {
      return Boolean.TRUE.equals(
          jdbc.sql(
                  "SELECT EXISTS (SELECT 1 FROM content_series WHERE workspace_id = ?"
                      + " AND lower(name) = lower(?))")
              .params(workspaceId, name)
              .query(Boolean.class)
              .single());
    }
    return Boolean.TRUE.equals(
        jdbc.sql(
                "SELECT EXISTS (SELECT 1 FROM content_series WHERE workspace_id = ?"
                    + " AND lower(name) = lower(?) AND id <> ?)")
            .params(workspaceId, name, excludeId)
            .query(Boolean.class)
            .single());
  }

  private ContentSeries map(ResultSet rs, int rowNum) throws SQLException {
    SeriesSchedule schedule = SeriesSchedule.fromMap(json.readMap(rs.getString("schedule")));
    SeriesBudget budget = SeriesBudget.fromMap(json.readMap(rs.getString("budget")));
    return new ContentSeries(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getObject("project_id", UUID.class),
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
        rs.getBoolean("automation_enabled"),
        ApprovalMode.parse(rs.getString("approval_mode")),
        schedule,
        budget,
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
