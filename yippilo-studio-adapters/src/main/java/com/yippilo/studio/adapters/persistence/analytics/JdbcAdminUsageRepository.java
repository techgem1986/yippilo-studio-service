package com.yippilo.studio.adapters.persistence.analytics;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Platform-wide admin usage aggregates (no owner filter; covers every account). */
@Repository
public class JdbcAdminUsageRepository implements AdminUsageRepository {

  private final JdbcClient jdbc;

  public JdbcAdminUsageRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public long countVideosCreated(Instant from, Instant to) {
    return jdbc.sql(
            "SELECT count(*) FROM video_projects"
                + " WHERE created_at >= ?::timestamptz AND created_at < ?::timestamptz")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query(Long.class)
        .single();
  }

  @Override
  public long countVideosPublished(Instant from, Instant to) {
    return jdbc.sql(
            "SELECT count(*) FROM publishing_jobs WHERE status = 'PUBLISHED'"
                + " AND published_at >= ?::timestamptz AND published_at < ?::timestamptz")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query(Long.class)
        .single();
  }

  @Override
  public long countTerminalPublishingJobs(Instant from, Instant to) {
    return jdbc.sql(
            "SELECT count(*) FROM publishing_jobs"
                + " WHERE status IN ('PUBLISHED', 'FAILED', 'CANCELLED')"
                + " AND COALESCE(published_at, updated_at) >= ?::timestamptz"
                + " AND COALESCE(published_at, updated_at) < ?::timestamptz")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query(Long.class)
        .single();
  }

  @Override
  public List<UsageSlice> usageSlices(Instant from, Instant to) {
    // Calls with no unit recorded are text calls, measured in tokens.
    return jdbc.sql(
            "SELECT COALESCE(g.provider_id::text, 'unrouted') AS provider_key,"
                + " COALESCE(p.provider_name, p.provider_code, 'Unknown provider')"
                + " AS provider_label,"
                + " g.task,"
                + " COALESCE(g.model_id::text, 'unrouted') AS model_key,"
                + " COALESCE(m.display_name, m.external_model_id, 'Unrouted model')"
                + " AS model_label,"
                + " CASE WHEN g.unit IS NOT NULL THEN g.unit"
                + " WHEN COALESCE(g.input_tokens, g.output_tokens) IS NOT NULL THEN 'token' END"
                + " AS measure,"
                + " g.usage_source IN ('PROVIDER_REPORTED', 'MEASURED') AS measured,"
                + " g.status = 'SUCCEEDED' AS succeeded,"
                + " g.cost_known,"
                + " g.actual_cost IS NOT NULL AS cost_reported,"
                + " count(*) AS row_count,"
                + " SUM(g.attempts) AS attempts,"
                + " SUM(CASE WHEN g.unit IS NOT NULL THEN COALESCE(g.quantity, 0)"
                + " ELSE COALESCE(g.input_tokens, 0) + COALESCE(g.output_tokens, 0) END)"
                + " AS quantity,"
                + " SUM(g.estimated_cost) AS estimated_cost,"
                + " SUM(g.actual_cost) AS actual_cost"
                + " FROM generation_usage g"
                + " LEFT JOIN ai_providers p ON p.id = g.provider_id"
                + " LEFT JOIN provider_models m ON m.id = g.model_id"
                + " WHERE g.created_at >= ?::timestamptz AND g.created_at < ?::timestamptz"
                + " GROUP BY 1, 2, 3, 4, 5, 6, 7, 8, 9, 10")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query((rs, rowNum) ->
            new UsageSlice(
                rs.getString("provider_key"),
                rs.getString("provider_label"),
                rs.getString("task"),
                rs.getString("model_key"),
                rs.getString("model_label"),
                rs.getString("measure"),
                rs.getBoolean("measured"),
                rs.getBoolean("succeeded"),
                rs.getBoolean("cost_known"),
                rs.getBoolean("cost_reported"),
                rs.getLong("row_count"),
                rs.getLong("attempts"),
                money(rs, "quantity"),
                money(rs, "estimated_cost"),
                money(rs, "actual_cost")))
        .list();
  }

  @Override
  public List<UsageBucket> usageBuckets(Instant from, Instant to, String unit) {
    String safeUnit = safeUnit(unit);
    return jdbc.sql(
            "SELECT date_trunc('"
                + safeUnit
                + "', created_at) AS bucket, SUM(attempts) AS calls,"
                + " COALESCE(SUM(estimated_cost) FILTER (WHERE actual_cost IS NULL), 0) AS spend"
                + " FROM generation_usage"
                + " WHERE created_at >= ?::timestamptz AND created_at < ?::timestamptz"
                + " GROUP BY bucket ORDER BY bucket")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query((rs, rowNum) ->
            new UsageBucket(bucketStart(rs), rs.getLong("calls"), money(rs, "spend")))
        .list();
  }

  @Override
  public List<CountBucket> videosCreatedBuckets(Instant from, Instant to, String unit) {
    String safeUnit = safeUnit(unit);
    return jdbc.sql(
            "SELECT date_trunc('"
                + safeUnit
                + "', created_at) AS bucket, count(*) AS total"
                + " FROM video_projects"
                + " WHERE created_at >= ?::timestamptz AND created_at < ?::timestamptz"
                + " GROUP BY bucket ORDER BY bucket")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query((rs, rowNum) -> new CountBucket(bucketStart(rs), rs.getLong("total")))
        .list();
  }

  @Override
  public List<CountBucket> videosPublishedBuckets(Instant from, Instant to, String unit) {
    String safeUnit = safeUnit(unit);
    return jdbc.sql(
            "SELECT date_trunc('"
                + safeUnit
                + "', published_at) AS bucket, count(*) AS total"
                + " FROM publishing_jobs WHERE status = 'PUBLISHED'"
                + " AND published_at >= ?::timestamptz AND published_at < ?::timestamptz"
                + " GROUP BY bucket ORDER BY bucket")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query((rs, rowNum) -> new CountBucket(bucketStart(rs), rs.getLong("total")))
        .list();
  }

  private static String safeUnit(String unit) {
    if ("hour".equals(unit) || "day".equals(unit) || "week".equals(unit)) {
      return unit;
    }
    return "day";
  }

  private static Instant bucketStart(ResultSet rs) throws SQLException {
    OffsetDateTime value = rs.getObject("bucket", OffsetDateTime.class);
    return value == null ? Instant.EPOCH : value.toInstant();
  }

  private static BigDecimal money(ResultSet rs, String column) throws SQLException {
    BigDecimal value = rs.getBigDecimal(column);
    return value == null ? BigDecimal.ZERO : value;
  }
}
