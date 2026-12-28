package com.yippilo.studio.adapters.persistence.automation;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Explicit SQL adapter for {@link AutomationRun} history (FR-AUTO-011, FR-AUTO-012). */
@Repository
public class JdbcAutomationRunRepository implements AutomationRunRepository {

  private static final String COLUMNS =
      "id, workspace_id, config_id, series_id, scheduled_for, started_at, \"trigger\", outcome,"
          + " stage, produced_script_id, produced_video_id, note, finished_at";

  private final JdbcClient jdbc;

  public JdbcAutomationRunRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<AutomationRun> insertIfAbsent(AutomationRun run) {
    int inserted =
        jdbc.sql(
                "INSERT INTO automation_runs (id, workspace_id, config_id, series_id,"
                    + " scheduled_for, started_at, \"trigger\", outcome, stage, produced_script_id,"
                    + " produced_video_id, note, finished_at) VALUES (?, ?, ?, ?,"
                    + " ?::timestamptz, ?::timestamptz, ?, ?, ?, ?, ?, ?, ?::timestamptz)"
                    + " ON CONFLICT (config_id, scheduled_for) DO NOTHING")
            .params(
                run.id(),
                run.workspaceId(),
                run.configId(),
                run.seriesId(),
                JsonCodec.toDb(run.scheduledFor()),
                JsonCodec.toDb(run.startedAt()),
                run.trigger(),
                run.outcome().name(),
                run.stage().name(),
                run.producedScriptId(),
                run.producedVideoId(),
                run.note(),
                JsonCodec.toDb(run.finishedAt()))
            .update();
    return inserted == 1 ? findById(run.id()) : Optional.empty();
  }

  @Override
  public AutomationRun update(AutomationRun run) {
    jdbc.sql(
            "UPDATE automation_runs SET outcome = ?, stage = ?, produced_script_id = ?,"
                + " produced_video_id = ?, note = ?, finished_at = ?::timestamptz WHERE id = ?")
        .params(
            run.outcome().name(),
            run.stage().name(),
            run.producedScriptId(),
            run.producedVideoId(),
            run.note(),
            JsonCodec.toDb(run.finishedAt()),
            run.id())
        .update();
    return findById(run.id()).orElseThrow();
  }

  @Override
  public Optional<AutomationRun> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM automation_runs WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<AutomationRun> findBySlot(UUID configId, Instant scheduledFor) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM automation_runs WHERE config_id = ? AND scheduled_for ="
                + " ?::timestamptz")
        .params(configId, JsonCodec.toDb(scheduledFor))
        .query(this::map)
        .optional();
  }

  @Override
  public List<AutomationRun> listRunning() {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM automation_runs WHERE outcome = 'RUNNING'"
                + " ORDER BY started_at, id")
        .query(this::map)
        .list();
  }

  @Override
  public int failStaleRunning(Instant startedBefore, String note, Instant finishedAt) {
    return jdbc.sql(
            "UPDATE automation_runs SET outcome = 'FAILED', note = ?, finished_at ="
                + " ?::timestamptz WHERE outcome = 'RUNNING' AND started_at <= ?::timestamptz")
        .params(note, JsonCodec.toDb(finishedAt), JsonCodec.toDb(startedBefore))
        .update();
  }

  @Override
  public List<AutomationRun> listByWorkspace(UUID workspaceId, UUID seriesId, int limit) {
    if (seriesId == null) {
      return jdbc.sql(
              "SELECT "
                  + COLUMNS
                  + " FROM automation_runs WHERE workspace_id = ?"
                  + " ORDER BY started_at DESC, id LIMIT ?")
          .params(workspaceId, Math.max(1, limit))
          .query(this::map)
          .list();
    }
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM automation_runs WHERE workspace_id = ? AND series_id = ?"
                + " ORDER BY started_at DESC, id LIMIT ?")
        .params(workspaceId, seriesId, Math.max(1, limit))
        .query(this::map)
        .list();
  }

  private AutomationRun map(ResultSet rs, int rowNum) throws SQLException {
    return new AutomationRun(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getObject("config_id", UUID.class),
        rs.getObject("series_id", UUID.class),
        JsonCodec.toInstant(rs.getObject("scheduled_for", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("started_at", OffsetDateTime.class)),
        rs.getString("trigger"),
        RunOutcome.valueOf(rs.getString("outcome")),
        AutomationStage.valueOf(rs.getString("stage")),
        rs.getObject("produced_script_id", UUID.class),
        rs.getObject("produced_video_id", UUID.class),
        rs.getString("note"),
        JsonCodec.toInstant(rs.getObject("finished_at", OffsetDateTime.class)));
  }
}
