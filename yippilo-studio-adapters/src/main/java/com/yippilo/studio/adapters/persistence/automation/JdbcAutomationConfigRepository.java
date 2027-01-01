package com.yippilo.studio.adapters.persistence.automation;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.domain.automation.AutomationApprovalMode;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationFrequency;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Explicit SQL adapter for {@link AutomationConfig} (FR-AUTO-001..008). */
@Repository
public class JdbcAutomationConfigRepository implements AutomationConfigRepository {

  private static final String COLUMNS =
      "id, user_id, series_id, enabled, paused, frequency, time_of_day, days_of_week,"
          + " timezone, destinations, auto_publish, script_approval, video_approval,"
          + " publishing_approval, budget, next_run_at, last_run_at, pause_reason, created_by,"
          + " created_at, updated_at, social_account_ids";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcAutomationConfigRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<AutomationConfig> listByUser(UUID userId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM automation_configs WHERE user_id = ?"
                + " ORDER BY created_at DESC, id")
        .param(userId)
        .query(this::map)
        .list();
  }

  @Override
  public Optional<AutomationConfig> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM automation_configs WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<AutomationConfig> findBySeries(UUID seriesId) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM automation_configs WHERE series_id = ?")
        .param(seriesId)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<AutomationConfig> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM automation_configs WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public void delete(UUID id) {
    jdbc.sql("DELETE FROM automation_configs WHERE id = ?").param(id).update();
  }

  @Override
  public AutomationConfig insert(AutomationConfig config) {
    jdbc.sql(
            "INSERT INTO automation_configs (id, user_id, series_id, enabled, paused,"
                + " frequency, time_of_day, days_of_week, timezone, destinations, auto_publish,"
                + " script_approval, video_approval, publishing_approval, budget, next_run_at,"
                + " last_run_at, pause_reason, created_by, created_at, updated_at,"
                + " social_account_ids) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                + " ?::jsonb, ?::timestamptz, ?::timestamptz, ?, ?, ?::timestamptz,"
                + " ?::timestamptz, ?::jsonb)")
        .params(
            config.id(),
            config.userId(),
            config.seriesId(),
            config.enabled(),
            config.paused(),
            config.frequency().name(),
            config.timeOfDay().toString(),
            joinDays(config.daysOfWeek()),
            config.timezone(),
            String.join(",", config.destinations()),
            config.autoPublish(),
            config.scriptApproval().name(),
            config.videoApproval().name(),
            config.publishingApproval().name(),
            json.write(config.budget()),
            JsonCodec.toDb(config.nextRunAt()),
            JsonCodec.toDb(config.lastRunAt()),
            config.pauseReason(),
            config.createdBy(),
            JsonCodec.toDb(config.createdAt()),
            JsonCodec.toDb(config.updatedAt()),
            json.write(joinedAccountIds(config)))
        .update();
    return findById(config.id()).orElseThrow();
  }

  @Override
  public AutomationConfig update(AutomationConfig config) {
    jdbc.sql(
            "UPDATE automation_configs SET enabled = ?, paused = ?, frequency = ?,"
                + " time_of_day = ?, days_of_week = ?, timezone = ?, destinations = ?,"
                + " auto_publish = ?, script_approval = ?, video_approval = ?,"
                + " publishing_approval = ?, budget = ?::jsonb, next_run_at = ?::timestamptz,"
                + " last_run_at = ?::timestamptz, pause_reason = ?, updated_at = ?::timestamptz,"
                + " social_account_ids = ?::jsonb WHERE id = ?")
        .params(
            config.enabled(),
            config.paused(),
            config.frequency().name(),
            config.timeOfDay().toString(),
            joinDays(config.daysOfWeek()),
            config.timezone(),
            String.join(",", config.destinations()),
            config.autoPublish(),
            config.scriptApproval().name(),
            config.videoApproval().name(),
            config.publishingApproval().name(),
            json.write(config.budget()),
            JsonCodec.toDb(config.nextRunAt()),
            JsonCodec.toDb(config.lastRunAt()),
            config.pauseReason(),
            JsonCodec.toDb(config.updatedAt()),
            json.write(joinedAccountIds(config)),
            config.id())
        .update();
    return findById(config.id()).orElseThrow();
  }

  @Override
  public List<AutomationConfig> listDue(Instant now, int limit) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM automation_configs WHERE enabled = TRUE AND paused ="
                + " FALSE AND next_run_at IS NOT NULL AND next_run_at <= ?::timestamptz"
                + " AND EXISTS (SELECT 1 FROM content_series s"
                + " WHERE s.id = automation_configs.series_id"
                + " AND s.mode = 'SERIES')"
                + " ORDER BY next_run_at, id LIMIT ?")
        .params(JsonCodec.toDb(now), Math.max(1, limit))
        .query(this::map)
        .list();
  }

  @Override
  public boolean claimSlot(
      UUID configId, Instant expectedNextRun, Instant newNextRun, Instant now) {
    int updated =
        jdbc.sql(
                "UPDATE automation_configs SET next_run_at = ?::timestamptz, updated_at ="
                    + " ?::timestamptz WHERE id = ? AND enabled = TRUE AND paused = FALSE AND"
                    + " next_run_at = ?::timestamptz"
                    + " AND EXISTS (SELECT 1 FROM content_series s"
                    + " WHERE s.id = automation_configs.series_id AND s.mode = 'SERIES')")
            .params(
                JsonCodec.toDb(newNextRun),
                JsonCodec.toDb(now),
                configId,
                JsonCodec.toDb(expectedNextRun))
            .update();
    return updated == 1;
  }

  @Override
  public void recordLastRun(UUID configId, Instant now) {
    jdbc.sql(
            "UPDATE automation_configs SET last_run_at = ?::timestamptz,"
                + " updated_at = ?::timestamptz WHERE id = ?")
        .params(JsonCodec.toDb(now), JsonCodec.toDb(now), configId)
        .update();
  }

  private AutomationConfig map(ResultSet rs, int rowNum) throws SQLException {
    return new AutomationConfig(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getObject("series_id", UUID.class),
        rs.getBoolean("enabled"),
        rs.getBoolean("paused"),
        AutomationFrequency.valueOf(rs.getString("frequency")),
        LocalTime.parse(rs.getString("time_of_day")),
        parseDays(rs.getString("days_of_week")),
        rs.getString("timezone"),
        splitList(rs.getString("destinations")),
        parseAccountIds(rs.getString("social_account_ids")),
        rs.getBoolean("auto_publish"),
        AutomationApprovalMode.valueOf(rs.getString("script_approval")),
        AutomationApprovalMode.valueOf(rs.getString("video_approval")),
        AutomationApprovalMode.valueOf(rs.getString("publishing_approval")),
        json.readMap(rs.getString("budget")),
        JsonCodec.toInstant(rs.getObject("next_run_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("last_run_at", OffsetDateTime.class)),
        rs.getString("pause_reason"),
        rs.getObject("created_by", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }

  private static List<String> joinedAccountIds(AutomationConfig config) {
    return config.socialAccountIds().stream().map(UUID::toString).toList();
  }

  private List<UUID> parseAccountIds(String json) {
    return this.json.readStringList(json).stream().map(UUID::fromString).toList();
  }

  private static String joinDays(List<Integer> days) {
    return days == null
        ? ""
        : days.stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse("");
  }

  private static List<Integer> parseDays(String value) {
    if (value == null || value.isBlank()) {
      return List.of();
    }
    return Arrays.stream(value.split(","))
        .map(String::trim)
        .filter(part -> !part.isEmpty())
        .map(Integer::valueOf)
        .toList();
  }

  private static List<String> splitList(String value) {
    if (value == null || value.isBlank()) {
      return List.of();
    }
    return Arrays.stream(value.split(","))
        .map(String::trim)
        .filter(part -> !part.isEmpty())
        .toList();
  }
}
