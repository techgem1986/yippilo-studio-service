package com.yippilo.studio.adapters.persistence.social;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.social.port.SocialOAuthApp;
import com.yippilo.studio.application.social.port.SocialOAuthAppRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcSocialOAuthAppRepository implements SocialOAuthAppRepository {

  private static final String COLUMNS =
      "provider, client_id, encrypted_client_secret, secret_key_version, updated_by, updated_at";

  private final JdbcClient jdbc;

  public JdbcSocialOAuthAppRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<SocialOAuthApp> findAll() {
    return jdbc.sql("SELECT " + COLUMNS + " FROM social_oauth_apps ORDER BY provider")
        .query(this::map)
        .list();
  }

  @Override
  public Optional<SocialOAuthApp> findByProvider(String provider) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM social_oauth_apps WHERE provider = ?")
        .param(provider)
        .query(this::map)
        .optional();
  }

  @Override
  public SocialOAuthApp upsert(SocialOAuthApp app) {
    jdbc.sql(
            "INSERT INTO social_oauth_apps (provider, client_id, encrypted_client_secret,"
                + " secret_key_version, updated_by, updated_at) VALUES (?, ?, ?, ?, ?,"
                + " ?::timestamptz) ON CONFLICT (provider) DO UPDATE SET"
                + " client_id = EXCLUDED.client_id,"
                + " encrypted_client_secret = EXCLUDED.encrypted_client_secret,"
                + " secret_key_version = EXCLUDED.secret_key_version,"
                + " updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at")
        .params(
            app.provider(),
            app.clientId(),
            app.encryptedClientSecret(),
            app.secretKeyVersion(),
            app.updatedBy(),
            JsonCodec.toDb(app.updatedAt()))
        .update();
    return findByProvider(app.provider())
        .orElseThrow(
            () -> new IllegalStateException("Social OAuth app upsert did not persist the row."));
  }

  @Override
  public void deleteByProvider(String provider) {
    jdbc.sql("DELETE FROM social_oauth_apps WHERE provider = ?").param(provider).update();
  }

  private SocialOAuthApp map(ResultSet rs, int rowNum) throws SQLException {
    return new SocialOAuthApp(
        rs.getString("provider"),
        rs.getString("client_id"),
        rs.getBytes("encrypted_client_secret"),
        rs.getString("secret_key_version"),
        rs.getObject("updated_by", java.util.UUID.class),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
