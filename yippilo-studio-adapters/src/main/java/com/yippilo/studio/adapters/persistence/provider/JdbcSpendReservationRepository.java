package com.yippilo.studio.adapters.persistence.provider;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.provider.port.SpendReservationRepository;
import com.yippilo.studio.domain.provider.ReservationState;
import com.yippilo.studio.domain.provider.SpendReservation;
import com.yippilo.studio.domain.provider.TaskType;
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
public class JdbcSpendReservationRepository implements SpendReservationRepository {

  private static final String COLUMNS =
      "id, user_id, credential_id, provider_id, model_id, series_id, task, idempotency_key,"
          + " currency, reserved_amount, settled_amount, state, created_at, updated_at";
  private static final String SPEND_EXPRESSION =
      "COALESCE(SUM(CASE WHEN state = 'DEBITED' THEN settled_amount ELSE reserved_amount END), 0)";

  private final JdbcClient jdbc;

  public JdbcSpendReservationRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<SpendReservation> findByIdempotencyKey(String idempotencyKey) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM spend_reservations WHERE idempotency_key = ?")
        .param(idempotencyKey)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<SpendReservation> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM spend_reservations WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public List<SpendReservation> listUncertainByUser(UUID userId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM spend_reservations"
                + " WHERE user_id = ? AND state = 'UNCERTAIN' ORDER BY created_at DESC LIMIT 100")
        .param(userId)
        .query(this::map)
        .list();
  }

  @Override
  public List<SpendReservation> listUncertain() {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM spend_reservations"
                + " WHERE state = 'UNCERTAIN' ORDER BY created_at DESC LIMIT 100")
        .query(this::map)
        .list();
  }

  @Override
  public void insert(SpendReservation reservation) {
    jdbc.sql(
            "INSERT INTO spend_reservations (id, user_id, credential_id, provider_id, model_id,"
                + " series_id, task, idempotency_key, currency, reserved_amount, settled_amount, state,"
                + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                + " ?::timestamptz, ?::timestamptz)")
        .params(
            reservation.id(),
            reservation.userId(),
            reservation.credentialId(),
            reservation.providerId(),
            reservation.modelId(),
            reservation.seriesId(),
            reservation.task().name(),
            reservation.idempotencyKey(),
            reservation.currency(),
            reservation.reservedAmount(),
            reservation.settledAmount(),
            reservation.state().name(),
            JsonCodec.toDb(reservation.createdAt()),
            JsonCodec.toDb(reservation.updatedAt()))
        .update();
  }

  @Override
  public void update(SpendReservation reservation) {
    jdbc.sql(
            "UPDATE spend_reservations SET settled_amount = ?, state = ?, updated_at = ?::timestamptz"
                + " WHERE id = ?")
        .params(
            reservation.settledAmount(),
            reservation.state().name(),
            JsonCodec.toDb(reservation.updatedAt()),
            reservation.id())
        .update();
  }

  @Override
  public BigDecimal sumByCredentialSince(UUID credentialId, Instant since) {
    return jdbc.sql(
            "SELECT "
                + SPEND_EXPRESSION
                + " FROM spend_reservations WHERE credential_id = ?"
                + " AND (state IN ('RESERVED', 'UNCERTAIN')"
                + " OR (state = 'DEBITED' AND created_at >= ?::timestamptz))")
        .params(credentialId, JsonCodec.toDb(since))
        .query(BigDecimal.class)
        .single();
  }

  @Override
  public BigDecimal sumByUserSince(UUID userId, Instant since) {
    return jdbc.sql(
            "SELECT "
                + SPEND_EXPRESSION
                + " FROM spend_reservations WHERE user_id = ?"
                + " AND (state IN ('RESERVED', 'UNCERTAIN')"
                + " OR (state = 'DEBITED' AND created_at >= ?::timestamptz))")
        .params(userId, JsonCodec.toDb(since))
        .query(BigDecimal.class)
        .single();
  }

  @Override
  public BigDecimal sumBySeriesSince(UUID seriesId, Instant since) {
    return jdbc.sql(
            "SELECT "
                + SPEND_EXPRESSION
                + " FROM spend_reservations WHERE series_id = ?"
                + " AND (state IN ('RESERVED', 'UNCERTAIN')"
                + " OR (state = 'DEBITED' AND created_at >= ?::timestamptz))")
        .params(seriesId, JsonCodec.toDb(since))
        .query(BigDecimal.class)
        .single();
  }

  private SpendReservation map(ResultSet rs, int rowNum) throws SQLException {
    return new SpendReservation(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getObject("credential_id", UUID.class),
        rs.getObject("provider_id", UUID.class),
        rs.getObject("model_id", UUID.class),
        rs.getObject("series_id", UUID.class),
        TaskType.valueOf(rs.getString("task")),
        rs.getString("idempotency_key"),
        rs.getString("currency"),
        rs.getBigDecimal("reserved_amount"),
        rs.getBigDecimal("settled_amount"),
        ReservationState.valueOf(rs.getString("state")),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
