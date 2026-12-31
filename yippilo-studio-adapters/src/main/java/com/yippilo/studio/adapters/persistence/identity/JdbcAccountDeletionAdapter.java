package com.yippilo.studio.adapters.persistence.identity;

import com.yippilo.studio.application.identity.port.AccountDeletionPort;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** JDBC account-deletion support: object-key discovery, cascade delete and admin counting. */
@Repository
public class JdbcAccountDeletionAdapter implements AccountDeletionPort {

  private final JdbcClient jdbc;

  public JdbcAccountDeletionAdapter(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<String> listObjectKeys(UUID userId) {
    return jdbc.sql(
            "SELECT object_key FROM media_asset_versions v"
                + " JOIN media_assets a ON a.id = v.asset_id WHERE a.user_id = ?"
                + " UNION"
                + " SELECT output_object_key FROM video_renders r"
                + " JOIN video_projects p ON p.id = r.project_id"
                + " WHERE p.user_id = ? AND output_object_key IS NOT NULL"
                + " UNION"
                + " SELECT thumbnail_object_key FROM video_renders r"
                + " JOIN video_projects p ON p.id = r.project_id"
                + " WHERE p.user_id = ? AND thumbnail_object_key IS NOT NULL")
        .params(userId, userId, userId)
        .query(String.class)
        .list();
  }

  @Override
  public int deleteUserRow(UUID userId) {
    return jdbc.sql("DELETE FROM users WHERE id = ?").param(userId).update();
  }

  @Override
  public long countAdmins() {
    return jdbc.sql("SELECT count(*) FROM users WHERE role = 'ADMIN'").query(Long.class).single();
  }
}
