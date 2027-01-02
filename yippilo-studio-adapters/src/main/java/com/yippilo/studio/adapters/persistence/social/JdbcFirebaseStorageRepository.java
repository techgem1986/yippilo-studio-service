package com.yippilo.studio.adapters.persistence.social;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.social.port.FirebaseStorageRepository;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcFirebaseStorageRepository implements FirebaseStorageRepository {

  private final JdbcClient jdbc;

  public JdbcFirebaseStorageRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Stored> find() {
    return jdbc.sql(
            "SELECT encrypted_service_account, key_version, client_email, project_id,"
                + " bucket, updated_by, updated_at FROM firebase_storage WHERE id = 1")
        .query(
            (rs, rowNum) ->
                new Stored(
                    rs.getBytes("encrypted_service_account"),
                    rs.getString("key_version"),
                    rs.getString("client_email"),
                    rs.getString("project_id"),
                    rs.getString("bucket"),
                    rs.getObject("updated_by", UUID.class),
                    JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class))))
        .optional();
  }

  @Override
  public void upsert(Stored setting) {
    jdbc.sql(
            "INSERT INTO firebase_storage (id, encrypted_service_account, key_version,"
                + " client_email, project_id, bucket, updated_by, updated_at)"
                + " VALUES (1, ?, ?, ?, ?, ?, ?, ?::timestamptz)"
                + " ON CONFLICT (id) DO UPDATE SET"
                + " encrypted_service_account = EXCLUDED.encrypted_service_account,"
                + " key_version = EXCLUDED.key_version, client_email = EXCLUDED.client_email,"
                + " project_id = EXCLUDED.project_id, bucket = EXCLUDED.bucket,"
                + " updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at")
        .params(
            setting.encryptedServiceAccount(),
            setting.keyVersion(),
            setting.clientEmail(),
            setting.projectId(),
            setting.bucket(),
            setting.updatedBy(),
            JsonCodec.toDb(setting.updatedAt()))
        .update();
  }

  @Override
  public void delete() {
    jdbc.sql("DELETE FROM firebase_storage WHERE id = 1").update();
  }
}
