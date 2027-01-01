package com.yippilo.studio.adapters.persistence.identity;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.identity.UserStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcUserRepository implements UserRepository {

  private static final String COLUMNS =
      "id, email, password_hash, display_name, role, status, email_verified,"
          + " preferences::text AS preferences, failed_login_attempts, locked_until,"
          + " created_at, updated_at";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcUserRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<UserAccount> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<UserAccount> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<UserAccount> findByEmail(String email) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE lower(email) = lower(?)")
        .param(email)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<UserAccount> findByEmailForUpdate(String email) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE lower(email) = lower(?) FOR UPDATE")
        .param(email)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<UserAccount> findByFirebaseUid(String uid) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE id = "
            + "(SELECT user_id FROM firebase_identities WHERE firebase_uid = ?)")
        .param(uid)
        .query(this::map)
        .optional();
  }

  @Override
  public boolean hasFirebaseIdentity(UUID userId) {
    return Boolean.TRUE.equals(
        jdbc.sql("SELECT EXISTS (SELECT 1 FROM firebase_identities WHERE user_id = ?)")
            .param(userId)
            .query(Boolean.class)
            .single());
  }

  @Override
  public void insertFirebaseIdentity(UUID userId, String uid) {
    jdbc.sql("INSERT INTO firebase_identities (user_id, firebase_uid) VALUES (?, ?)")
        .params(userId, uid)
        .update();
  }

  @Override
  public void insert(UserAccount user) {
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, role, status,"
                + " email_verified, preferences, failed_login_attempts, locked_until, created_at,"
                + " updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?::timestamptz,"
                + " ?::timestamptz, ?::timestamptz)")
        .params(
            user.id(),
            user.email(),
            user.passwordHash(),
            user.displayName(),
            user.role().name(),
            user.status().name(),
            user.emailVerified(),
            json.write(user.preferences()),
            user.failedLoginAttempts(),
            JsonCodec.toDb(user.lockedUntil()),
            JsonCodec.toDb(user.createdAt()),
            JsonCodec.toDb(user.updatedAt()))
        .update();
  }

  @Override
  public void update(UserAccount user) {
    jdbc.sql(
            "UPDATE users SET email = ?, password_hash = ?, display_name = ?, role = ?, status = ?,"
                + " email_verified = ?, preferences = ?::jsonb, failed_login_attempts = ?,"
                + " locked_until = ?::timestamptz, updated_at = ?::timestamptz WHERE id = ?")
        .params(
            user.email(),
            user.passwordHash(),
            user.displayName(),
            user.role().name(),
            user.status().name(),
            user.emailVerified(),
            json.write(user.preferences()),
            user.failedLoginAttempts(),
            JsonCodec.toDb(user.lockedUntil()),
            JsonCodec.toDb(user.updatedAt()),
            user.id())
        .update();
  }

  @Override
  public boolean existsByEmail(String email) {
    return Boolean.TRUE.equals(
        jdbc.sql("SELECT EXISTS (SELECT 1 FROM users WHERE lower(email) = lower(?))")
            .param(email)
            .query(Boolean.class)
            .single());
  }

  @Override
  public long count() {
    Long value = jdbc.sql("SELECT count(*) FROM users").query(Long.class).single();
    return value == null ? 0 : value;
  }

  @Override
  public void lockBootstrap() {
    jdbc.sql("SELECT pg_advisory_xact_lock(7952483061201)")
        .query((rs, rowNum) -> rs.getObject(1))
        .single();
  }

  private UserAccount map(ResultSet rs, int rowNum) throws SQLException {
    OffsetDateTime locked = rs.getObject("locked_until", OffsetDateTime.class);
    return new UserAccount(
        rs.getObject("id", UUID.class),
        rs.getString("email"),
        rs.getString("password_hash"),
        rs.getString("display_name"),
        UserRole.valueOf(rs.getString("role")),
        UserStatus.valueOf(rs.getString("status")),
        rs.getBoolean("email_verified"),
        json.readMap(rs.getString("preferences")),
        rs.getInt("failed_login_attempts"),
        JsonCodec.toInstant(locked),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
