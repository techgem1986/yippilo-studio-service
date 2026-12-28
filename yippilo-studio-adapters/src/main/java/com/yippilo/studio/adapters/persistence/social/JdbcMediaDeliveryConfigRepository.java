package com.yippilo.studio.adapters.persistence.social;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.social.port.MediaDeliveryConfigRepository;
import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import com.yippilo.studio.domain.social.MediaDeliveryMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcMediaDeliveryConfigRepository implements MediaDeliveryConfigRepository {

  private final JdbcClient jdbc;

  public JdbcMediaDeliveryConfigRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<MediaDeliveryConfig> findByWorkspace(UUID workspaceId) {
    return jdbc.sql(
            "SELECT workspace_id, mode, public_base_url, signed_url_ttl_seconds,"
                + " reachability_verified_at, updated_at FROM media_delivery_config"
                + " WHERE workspace_id = ?")
        .param(workspaceId)
        .query(this::map)
        .optional();
  }

  @Override
  public MediaDeliveryConfig upsert(MediaDeliveryConfig config) {
    jdbc.sql(
            "INSERT INTO media_delivery_config (workspace_id, mode, public_base_url,"
                + " signed_url_ttl_seconds, reachability_verified_at, updated_at) VALUES (?, ?,"
                + " ?, ?, ?::timestamptz, ?::timestamptz) ON CONFLICT (workspace_id) DO UPDATE"
                + " SET mode = EXCLUDED.mode, public_base_url = EXCLUDED.public_base_url,"
                + " signed_url_ttl_seconds = EXCLUDED.signed_url_ttl_seconds,"
                + " reachability_verified_at = EXCLUDED.reachability_verified_at,"
                + " updated_at = EXCLUDED.updated_at")
        .params(
            config.workspaceId(),
            config.mode().name(),
            config.publicBaseUrl(),
            config.signedUrlTtlSeconds(),
            JsonCodec.toDb(config.reachabilityVerifiedAt()),
            JsonCodec.toDb(config.updatedAt()))
        .update();
    return findByWorkspace(config.workspaceId()).orElseThrow();
  }

  private MediaDeliveryConfig map(ResultSet rs, int rowNum) throws SQLException {
    return new MediaDeliveryConfig(
        rs.getObject("workspace_id", UUID.class),
        MediaDeliveryMode.valueOf(rs.getString("mode")),
        rs.getString("public_base_url"),
        rs.getInt("signed_url_ttl_seconds"),
        JsonCodec.toInstant(rs.getObject("reachability_verified_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
