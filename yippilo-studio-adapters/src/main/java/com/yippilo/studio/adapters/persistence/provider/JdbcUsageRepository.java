package com.yippilo.studio.adapters.persistence.provider;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.provider.port.UsageRepository;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.CostType;
import com.yippilo.studio.domain.provider.GenerationUsage;
import com.yippilo.studio.domain.provider.TaskType;
import com.yippilo.studio.domain.provider.UsageSource;
import com.yippilo.studio.domain.provider.UsageStatus;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcUsageRepository implements UsageRepository {

  private static final String COLUMNS =
      "id, user_id, credential_id, provider_id, model_id, task, billing_mode, status,"
          + " failure_class, input_tokens, output_tokens, quantity, unit, estimated_cost,"
          + " actual_cost, cost_type, usage_source, currency, idempotency_key, reservation_id,"
          + " request_id, created_at, cost_known, attempts";

  private final JdbcClient jdbc;

  public JdbcUsageRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(GenerationUsage usage) {
    jdbc.sql(
            "INSERT INTO generation_usage (id, user_id, credential_id, provider_id, model_id,"
                + " task, billing_mode, status, failure_class, input_tokens, output_tokens,"
                + " quantity, unit, estimated_cost, actual_cost, cost_type, usage_source, currency,"
                + " idempotency_key, reservation_id, request_id, created_at, cost_known, attempts)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                + " ?::timestamptz, ?, ?)")
        .params(
            usage.id(),
            usage.userId(),
            usage.credentialId(),
            usage.providerId(),
            usage.modelId(),
            usage.task().name(),
            usage.billingMode().name(),
            usage.status().name(),
            usage.failureClass(),
            usage.inputTokens(),
            usage.outputTokens(),
            usage.quantity(),
            usage.unit(),
            usage.estimatedCost(),
            usage.actualCost(),
            usage.costType().name(),
            usage.usageSource().name(),
            usage.currency(),
            usage.idempotencyKey(),
            usage.reservationId(),
            usage.requestId(),
            JsonCodec.toDb(usage.createdAt()),
            usage.costKnown(),
            usage.attempts())
        .update();
  }

  @Override
  public boolean existsForReservation(UUID reservationId) {
    if (reservationId == null) {
      return false;
    }
    return Boolean.TRUE.equals(
        jdbc.sql("SELECT EXISTS (SELECT 1 FROM generation_usage WHERE reservation_id = ?)")
            .param(reservationId)
            .query(Boolean.class)
            .single());
  }

  @Override
  public Optional<GenerationUsage> findByReservationId(UUID reservationId) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM generation_usage WHERE reservation_id = ?")
        .param(reservationId)
        .query(this::map)
        .optional();
  }

  @Override
  public List<GenerationUsage> listByUser(UUID userId, int offset, int limit) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM generation_usage WHERE user_id = ?"
                + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?")
        .params(userId, limit, offset)
        .query(this::map)
        .list();
  }

  @Override
  public long countByUser(UUID userId) {
    return jdbc.sql("SELECT count(*) FROM generation_usage WHERE user_id = ?")
        .param(userId)
        .query(Long.class)
        .single();
  }

  @Override
  public List<UsageTotals> summarizeByProvider(UUID userId, Instant from, Instant to) {
    return jdbc.sql(
            "SELECT provider_id, COUNT(*) AS requests,"
                + " COALESCE(SUM(input_tokens), 0) AS input_tokens,"
                + " COALESCE(SUM(output_tokens), 0) AS output_tokens,"
                + " COALESCE(SUM(estimated_cost), 0) AS estimated_cost,"
                + " SUM(actual_cost) AS actual_cost"
                + " FROM generation_usage WHERE user_id = ?"
                + " AND created_at >= ?::timestamptz AND created_at < ?::timestamptz"
                + " GROUP BY provider_id ORDER BY provider_id")
        .params(userId, JsonCodec.toDb(from), JsonCodec.toDb(to))
        .query((rs, rowNum) ->
            new UsageTotals(
                rs.getObject("provider_id", UUID.class),
                rs.getLong("requests"),
                rs.getLong("input_tokens"),
                rs.getLong("output_tokens"),
                rs.getBigDecimal("estimated_cost"),
                rs.getBigDecimal("actual_cost")))
        .list();
  }

  private GenerationUsage map(ResultSet rs, int rowNum) throws SQLException {
    BigDecimal quantity = rs.getBigDecimal("quantity");
    return new GenerationUsage(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getObject("credential_id", UUID.class),
        rs.getObject("provider_id", UUID.class),
        rs.getObject("model_id", UUID.class),
        TaskType.valueOf(rs.getString("task")),
        BillingMode.valueOf(rs.getString("billing_mode")),
        UsageStatus.valueOf(rs.getString("status")),
        rs.getString("failure_class"),
        (Integer) rs.getObject("input_tokens"),
        (Integer) rs.getObject("output_tokens"),
        quantity,
        rs.getString("unit"),
        rs.getBigDecimal("estimated_cost"),
        rs.getBigDecimal("actual_cost"),
        CostType.valueOf(rs.getString("cost_type")),
        UsageSource.valueOf(rs.getString("usage_source")),
        rs.getString("currency"),
        rs.getString("idempotency_key"),
        rs.getObject("reservation_id", UUID.class),
        rs.getString("request_id"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        rs.getBoolean("cost_known"),
        rs.getInt("attempts"));
  }
}
