package com.yippilo.studio.adapters.persistence.social;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.social.port.MediaDeliveryConfigRepository;
import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import com.yippilo.studio.domain.social.MediaDeliveryMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Singleton platform media-delivery configuration (V020 made it platform-wide). */
@Repository
public class JdbcMediaDeliveryConfigRepository implements MediaDeliveryConfigRepository {

  private final JdbcClient jdbc;

  public JdbcMediaDeliveryConfigRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<MediaDeliveryConfig> find() {
    return jdbc.sql(
            "SELECT mode, public_base_url, signed_url_ttl_seconds,"
                + " reachability_verified_at, updated_at FROM media_delivery_config"
                + " WHERE singleton = TRUE")
        .query(this::map)
        .optional();
  }

  @Override
  public MediaDeliveryConfig upsert(MediaDeliveryConfig config) {
    jdbc.sql(
            "INSERT INTO media_delivery_config (singleton, mode, public_base_url,"
                + " signed_url_ttl_seconds, reachability_verified_at, updated_at)"
                + " VALUES (TRUE, ?, ?, ?, ?::timestamptz, ?::timestamptz)"
                + " ON CONFLICT (singleton) DO UPDATE SET mode = EXCLUDED.mode,"
                + " public_base_url = EXCLUDED.public_base_url,"
                + " signed_url_ttl_seconds = EXCLUDED.signed_url_ttl_seconds,"
                + " reachability_verified_at = EXCLUDED.reachability_verified_at,"
                + " updated_at = EXCLUDED.updated_at")
        .params(
            config.mode().name(),
            config.publicBaseUrl(),
            config.signedUrlTtlSeconds(),
            JsonCodec.toDb(config.reachabilityVerifiedAt()),
            JsonCodec.toDb(config.updatedAt()))
        .update();
    return find().orElseThrow();
  }

  private MediaDeliveryConfig map(ResultSet rs, int rowNum) throws SQLException {
    return new MediaDeliveryConfig(
        MediaDeliveryMode.valueOf(rs.getString("mode")),
        rs.getString("public_base_url"),
        rs.getInt("signed_url_ttl_seconds"),
        JsonCodec.toInstant(rs.getObject("reachability_verified_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
