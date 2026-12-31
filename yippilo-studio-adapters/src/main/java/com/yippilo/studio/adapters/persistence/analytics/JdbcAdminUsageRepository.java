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
  public UsageTotals usageTotals(Instant from, Instant to) {
    return jdbc.sql(
            "SELECT count(*) AS calls,"
                + " COALESCE(SUM(input_tokens), 0) AS input_tokens,"
                + " COALESCE(SUM(output_tokens), 0) AS output_tokens,"
                + " COALESCE(SUM(estimated_cost), 0) AS estimated_cost,"
                + " COALESCE(SUM(COALESCE(actual_cost, 0)), 0) AS actual_cost,"
                + " COALESCE(SUM(COALESCE(actual_cost, estimated_cost)), 0) AS total_cost,"
                + " count(actual_cost) AS actual_rows"
                + " FROM generation_usage"
                + " WHERE created_at >= ?::timestamptz AND created_at < ?::timestamptz")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query((rs, rowNum) ->
            new UsageTotals(
                rs.getLong("calls"),
                rs.getLong("input_tokens"),
                rs.getLong("output_tokens"),
                money(rs, "estimated_cost"),
                money(rs, "actual_cost"),
                money(rs, "total_cost"),
                rs.getLong("actual_rows")))
        .single();
  }

  @Override
  public List<BreakdownRow> usageByProvider(Instant from, Instant to) {
    return jdbc.sql(
            "SELECT COALESCE(g.provider_id::text, 'unrouted') AS key,"
                + " COALESCE(p.provider_name, p.provider_code, 'Unknown provider') AS label,"
                + " count(*) AS calls,"
                + " COALESCE(SUM(g.input_tokens), 0) AS input_tokens,"
                + " COALESCE(SUM(g.output_tokens), 0) AS output_tokens,"
                + " COALESCE(SUM(g.estimated_cost), 0) AS estimated_cost,"
                + " COALESCE(SUM(COALESCE(g.actual_cost, g.estimated_cost)), 0) AS total_cost"
                + " FROM generation_usage g"
                + " LEFT JOIN ai_providers p ON p.id = g.provider_id"
                + " WHERE g.created_at >= ?::timestamptz AND g.created_at < ?::timestamptz"
                + " GROUP BY g.provider_id, p.provider_name, p.provider_code"
                + " ORDER BY total_cost DESC, label")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query(this::mapBreakdown)
        .list();
  }

  @Override
  public List<BreakdownRow> usageByTask(Instant from, Instant to) {
    return jdbc.sql(
            "SELECT g.task AS key, g.task AS label, count(*) AS calls,"
                + " COALESCE(SUM(g.input_tokens), 0) AS input_tokens,"
                + " COALESCE(SUM(g.output_tokens), 0) AS output_tokens,"
                + " COALESCE(SUM(g.estimated_cost), 0) AS estimated_cost,"
                + " COALESCE(SUM(COALESCE(g.actual_cost, g.estimated_cost)), 0) AS total_cost"
                + " FROM generation_usage g"
                + " WHERE g.created_at >= ?::timestamptz AND g.created_at < ?::timestamptz"
                + " GROUP BY g.task ORDER BY total_cost DESC, g.task")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query(this::mapBreakdown)
        .list();
  }

  @Override
  public List<BreakdownRow> usageByModel(Instant from, Instant to) {
    return jdbc.sql(
            "SELECT COALESCE(g.model_id::text, 'unrouted') AS key,"
                + " COALESCE(m.display_name, m.external_model_id, 'Unrouted model') AS label,"
                + " count(*) AS calls,"
                + " COALESCE(SUM(g.input_tokens), 0) AS input_tokens,"
                + " COALESCE(SUM(g.output_tokens), 0) AS output_tokens,"
                + " COALESCE(SUM(g.estimated_cost), 0) AS estimated_cost,"
                + " COALESCE(SUM(COALESCE(g.actual_cost, g.estimated_cost)), 0) AS total_cost"
                + " FROM generation_usage g"
                + " LEFT JOIN provider_models m ON m.id = g.model_id"
                + " WHERE g.created_at >= ?::timestamptz AND g.created_at < ?::timestamptz"
                + " GROUP BY g.model_id, m.display_name, m.external_model_id"
                + " ORDER BY total_cost DESC, label")
        .params(JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query(this::mapBreakdown)
        .list();
  }

  @Override
  public List<UsageBucket> usageBuckets(Instant from, Instant to, String unit) {
    String safeUnit = safeUnit(unit);
    return jdbc.sql(
            "SELECT date_trunc('"
                + safeUnit
                + "', created_at) AS bucket, count(*) AS calls,"
                + " COALESCE(SUM(COALESCE(actual_cost, estimated_cost)), 0) AS spend"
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

  private BreakdownRow mapBreakdown(ResultSet rs, int rowNum) throws SQLException {
    return new BreakdownRow(
        rs.getString("key"),
        rs.getString("label"),
        rs.getLong("calls"),
        rs.getLong("input_tokens"),
        rs.getLong("output_tokens"),
        money(rs, "estimated_cost"),
        money(rs, "total_cost"));
  }
}
