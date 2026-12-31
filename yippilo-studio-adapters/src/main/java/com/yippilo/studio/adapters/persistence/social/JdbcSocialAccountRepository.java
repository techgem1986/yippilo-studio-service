package com.yippilo.studio.adapters.persistence.social;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.social.port.OAuthState;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.domain.social.AuthorizationStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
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
public class JdbcSocialAccountRepository implements SocialAccountRepository {

  private static final String COLUMNS =
      "id, user_id, aad_scope_id, platform, external_account_id, account_name, account_type,"
          + " authorization_status, scopes, encrypted_access_token, encrypted_refresh_token,"
          + " token_key_version, token_expires_at, connected_by, last_error, created_at, updated_at";
  private static final String STATE_COLUMNS =
      "state, user_id, platform, code_verifier, redirect_uri, account_lookup,"
          + " expires_at, consumed_at, created_at";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcSocialAccountRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public SocialAccount upsert(SocialAccount account) {
    jdbc.sql(
            "INSERT INTO social_accounts (id, user_id, aad_scope_id, platform, external_account_id,"
                + " account_name, account_type, authorization_status, scopes,"
                + " encrypted_access_token, encrypted_refresh_token, token_key_version,"
                + " token_expires_at, connected_by, last_error, created_at, updated_at) VALUES"
                + " (?, ?, ?::uuid, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?::timestamptz, ?, ?,"
                + " ?::timestamptz, ?::timestamptz) ON CONFLICT (user_id, platform,"
                + " external_account_id) DO UPDATE SET account_name = EXCLUDED.account_name,"
                + " aad_scope_id = EXCLUDED.aad_scope_id,"
                + " account_type = EXCLUDED.account_type,"
                + " authorization_status = EXCLUDED.authorization_status,"
                + " scopes = EXCLUDED.scopes,"
                + " encrypted_access_token = EXCLUDED.encrypted_access_token,"
                + " encrypted_refresh_token = EXCLUDED.encrypted_refresh_token,"
                + " token_key_version = EXCLUDED.token_key_version,"
                + " token_expires_at = EXCLUDED.token_expires_at,"
                + " connected_by = EXCLUDED.connected_by, last_error = EXCLUDED.last_error,"
                + " updated_at = EXCLUDED.updated_at")
        .params(
            account.id(),
            account.userId(),
            account.aadScopeId(),
            account.platform().name(),
            account.externalAccountId(),
            account.accountName(),
            account.accountType(),
            account.authorizationStatus().name(),
            json.write(account.scopes()),
            account.encryptedAccessToken(),
            account.encryptedRefreshToken(),
            account.tokenKeyVersion(),
            JsonCodec.toDb(account.tokenExpiresAt()),
            account.connectedBy(),
            account.lastError(),
            JsonCodec.toDb(account.createdAt()),
            JsonCodec.toDb(account.updatedAt()))
        .update();
    return findByExternal(account.userId(), account.platform(), account.externalAccountId())
        .orElseThrow(
            () -> new IllegalStateException("Social account upsert did not persist the row."));
  }

  @Override
  public Optional<SocialAccount> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM social_accounts WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<SocialAccount> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM social_accounts WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<SocialAccount> findByExternal(
      UUID userId, SocialPlatform platform, String externalAccountId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM social_accounts WHERE user_id = ? AND platform = ?"
                + " AND external_account_id = ?")
        .params(userId, platform.name(), externalAccountId)
        .query(this::map)
        .optional();
  }

  @Override
  public List<SocialAccount> listByUser(UUID userId) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM social_accounts WHERE user_id = ? ORDER BY created_at, id")
        .param(userId)
        .query(this::map)
        .list();
  }

  @Override
  public boolean deleteById(UUID id) {
    return jdbc.sql("DELETE FROM social_accounts WHERE id = ?").param(id).update() > 0;
  }

  @Override
  public int markExpired(Instant now) {
    OffsetDateTime at = JsonCodec.toDb(now);
    return jdbc.sql(
            "UPDATE social_accounts SET authorization_status = 'EXPIRED',"
                + " last_error = COALESCE(last_error, 'Token expired; reconnect the account.'),"
                + " updated_at = ?::timestamptz WHERE authorization_status = 'CONNECTED'"
                + " AND token_expires_at IS NOT NULL AND token_expires_at < ?::timestamptz")
        .params(at, at)
        .update();
  }

  @Override
  public boolean updateStatus(UUID id, AuthorizationStatus status, String error, Instant now) {
    return jdbc.sql(
                "UPDATE social_accounts SET authorization_status = ?, last_error = ?,"
                    + " updated_at = ?::timestamptz WHERE id = ?")
            .params(status.name(), error, JsonCodec.toDb(now), id)
            .update()
        > 0;
  }

  @Override
  public void insertOAuthState(OAuthState state) {
    jdbc.sql(
            "INSERT INTO oauth_states (state, user_id, platform, code_verifier,"
                + " redirect_uri, account_lookup, expires_at, consumed_at, created_at) VALUES"
                + " (?, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz, ?::timestamptz)")
        .params(
            state.state(),
            state.userId(),
            state.platform().name(),
            state.codeVerifier(),
            state.redirectUri(),
            state.accountLookup(),
            JsonCodec.toDb(state.expiresAt()),
            JsonCodec.toDb(state.consumedAt()),
            JsonCodec.toDb(state.createdAt()))
        .update();
  }

  @Override
  public boolean updateOAuthStateLookup(String state, String lookup) {
    return jdbc.sql("UPDATE oauth_states SET account_lookup = ? WHERE state = ?")
            .params(lookup, state)
            .update()
        > 0;
  }

  @Override
  public Optional<OAuthState> consumeOAuthState(String state) {
    return jdbc.sql(
            "UPDATE oauth_states SET consumed_at = now() WHERE state = ? AND consumed_at IS NULL"
                + " RETURNING "
                + STATE_COLUMNS)
        .param(state)
        .query(this::mapState)
        .optional();
  }

  @Override
  public int deleteExpiredOAuthStates(Instant now) {
    return jdbc.sql("DELETE FROM oauth_states WHERE expires_at < ?::timestamptz")
        .param(JsonCodec.toDb(now))
        .update();
  }

  @Override
  public List<SocialAccount> listWithLegacyScope() {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM social_accounts WHERE aad_scope_id IS NOT NULL"
                + " ORDER BY created_at, id")
        .query(this::map)
        .list();
  }

  @Override
  public boolean migrateTokenScope(
      UUID id,
      byte[] encryptedAccessToken,
      byte[] encryptedRefreshToken,
      String keyVersion,
      Instant now) {
    return jdbc.sql(
                "UPDATE social_accounts SET encrypted_access_token = ?, encrypted_refresh_token = ?,"
                    + " token_key_version = ?, aad_scope_id = NULL, updated_at = ?::timestamptz"
                    + " WHERE id = ? AND aad_scope_id IS NOT NULL")
            .params(
                encryptedAccessToken, encryptedRefreshToken, keyVersion, JsonCodec.toDb(now), id)
            .update()
        > 0;
  }

  private SocialAccount map(ResultSet rs, int rowNum) throws SQLException {
    return new SocialAccount(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getObject("aad_scope_id", UUID.class),
        SocialPlatform.valueOf(rs.getString("platform")),
        rs.getString("external_account_id"),
        rs.getString("account_name"),
        rs.getString("account_type"),
        AuthorizationStatus.valueOf(rs.getString("authorization_status")),
        json.readStringList(rs.getString("scopes")),
        rs.getBytes("encrypted_access_token"),
        rs.getBytes("encrypted_refresh_token"),
        rs.getString("token_key_version"),
        JsonCodec.toInstant(rs.getObject("token_expires_at", OffsetDateTime.class)),
        rs.getObject("connected_by", UUID.class),
        rs.getString("last_error"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }

  private OAuthState mapState(ResultSet rs, int rowNum) throws SQLException {
    return new OAuthState(
        rs.getString("state"),
        rs.getObject("user_id", UUID.class),
        SocialPlatform.valueOf(rs.getString("platform")),
        rs.getString("code_verifier"),
        rs.getString("redirect_uri"),
        rs.getString("account_lookup"),
        JsonCodec.toInstant(rs.getObject("expires_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("consumed_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
