package com.yippilo.studio.adapters.persistence.identity;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.identity.port.EmailTokenRepository;
import com.yippilo.studio.domain.identity.EmailToken;
import com.yippilo.studio.domain.identity.EmailTokenPurpose;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcEmailTokenRepository implements EmailTokenRepository {

  private final JdbcClient jdbc;

  public JdbcEmailTokenRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(EmailToken token) {
    jdbc.sql(
            "INSERT INTO email_tokens (id, user_id, purpose, token_hash, expires_at, consumed_at,"
                + " created_at) VALUES (?, ?, ?, ?, ?::timestamptz, ?::timestamptz, ?::timestamptz)")
        .params(
            token.id(),
            token.userId(),
            token.purpose().name(),
            token.tokenHash(),
            JsonCodec.toDb(token.expiresAt()),
            JsonCodec.toDb(token.consumedAt()),
            JsonCodec.toDb(token.createdAt()))
        .update();
  }

  @Override
  public Optional<EmailToken> consume(
      String tokenHash, EmailTokenPurpose purpose, Instant consumedAt) {
    return jdbc.sql(
            "UPDATE email_tokens SET consumed_at = ?::timestamptz"
                + " WHERE token_hash = ? AND purpose = ? AND consumed_at IS NULL"
                + " AND expires_at > ?::timestamptz"
                + " RETURNING id, user_id, purpose, token_hash, expires_at, consumed_at, created_at")
        .params(JsonCodec.toDb(consumedAt), tokenHash, purpose.name(), JsonCodec.toDb(consumedAt))
        .query(this::map)
        .optional();
  }

  @Override
  public void deleteUsableFor(UUID userId, EmailTokenPurpose purpose) {
    jdbc.sql(
            "DELETE FROM email_tokens WHERE user_id = ? AND purpose = ? AND consumed_at IS NULL"
                + " AND expires_at > now()")
        .params(userId, purpose.name())
        .update();
  }

  private EmailToken map(ResultSet rs, int rowNum) throws SQLException {
    OffsetDateTime consumed = rs.getObject("consumed_at", OffsetDateTime.class);
    return new EmailToken(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        EmailTokenPurpose.valueOf(rs.getString("purpose")),
        rs.getString("token_hash"),
        JsonCodec.toInstant(rs.getObject("expires_at", OffsetDateTime.class)),
        JsonCodec.toInstant(consumed),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
