package com.yippilo.studio.adapters.persistence.provider;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.ProviderCredential;
import com.yippilo.studio.domain.provider.ValidationStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Platform provider credentials; aad_scope_id keeps legacy workspace-bound ciphertext readable. */
@Repository
public class JdbcCredentialRepository implements CredentialRepository {

  private static final String COLUMNS =
      "id, aad_scope_id, provider_id, credential_name, billing_mode, encrypted_secret,"
          + " masked_secret, encryption_key_version, validation_status, last_validated_at, enabled,"
          + " created_by, created_at, updated_at";

  private final JdbcClient jdbc;

  public JdbcCredentialRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<ProviderCredential> listAll() {
    return jdbc.sql("SELECT " + COLUMNS + " FROM provider_credentials ORDER BY created_at, id")
        .query(this::map)
        .list();
  }

  @Override
  public List<ProviderCredential> listByProvider(UUID providerId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM provider_credentials WHERE provider_id = ?"
                + " ORDER BY created_at, id")
        .param(providerId)
        .query(this::map)
        .list();
  }

  @Override
  public Optional<ProviderCredential> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM provider_credentials WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<ProviderCredential> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM provider_credentials WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public void insert(ProviderCredential credential) {
    jdbc.sql(
            "INSERT INTO provider_credentials (id, aad_scope_id, provider_id, credential_name,"
                + " billing_mode, encrypted_secret, masked_secret, encryption_key_version,"
                + " validation_status, last_validated_at, enabled, created_by, created_at,"
                + " updated_at) VALUES (?, ?::uuid, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?, ?::uuid,"
                + " ?::timestamptz, ?::timestamptz)")
        .params(
            credential.id(),
            credential.aadScopeId(),
            credential.providerId(),
            credential.credentialName(),
            credential.billingMode().name(),
            credential.encryptedSecret(),
            credential.maskedSecret(),
            credential.encryptionKeyVersion(),
            credential.validationStatus().name(),
            JsonCodec.toDb(credential.lastValidatedAt()),
            credential.enabled(),
            credential.createdBy(),
            JsonCodec.toDb(credential.createdAt()),
            JsonCodec.toDb(credential.updatedAt()))
        .update();
  }

  @Override
  public boolean updateSecret(
      UUID id,
      String expectedKeyVersion,
      byte[] encryptedSecret,
      String newKeyVersion,
      Instant now) {
    return jdbc.sql(
                "UPDATE provider_credentials SET encrypted_secret = ?, encryption_key_version = ?,"
                    + " updated_at = ?::timestamptz WHERE id = ? AND encryption_key_version = ?")
            .params(encryptedSecret, newKeyVersion, JsonCodec.toDb(now), id, expectedKeyVersion)
            .update()
        > 0;
  }

  @Override
  public void updateValidation(UUID id, ValidationStatus status, Instant validatedAt, Instant now) {
    jdbc.sql(
            "UPDATE provider_credentials SET validation_status = ?, last_validated_at = ?::timestamptz,"
                + " updated_at = ?::timestamptz WHERE id = ?")
        .params(status.name(), JsonCodec.toDb(validatedAt), JsonCodec.toDb(now), id)
        .update();
  }

  @Override
  public void updateEnabled(UUID id, boolean enabled, Instant now) {
    jdbc.sql(
            "UPDATE provider_credentials SET enabled = ?, updated_at = ?::timestamptz WHERE id = ?")
        .params(enabled, JsonCodec.toDb(now), id)
        .update();
  }

  @Override
  public boolean deleteById(UUID id) {
    return jdbc.sql("DELETE FROM provider_credentials WHERE id = ?").param(id).update() > 0;
  }

  @Override
  public int deleteByProvider(UUID providerId) {
    return jdbc.sql("DELETE FROM provider_credentials WHERE provider_id = ?")
        .param(providerId)
        .update();
  }

  @Override
  public boolean migrateAadScope(
      UUID id, byte[] encryptedSecret, String newKeyVersion, Instant now) {
    return jdbc.sql(
                "UPDATE provider_credentials SET encrypted_secret = ?, encryption_key_version = ?,"
                    + " aad_scope_id = NULL, updated_at = ?::timestamptz"
                    + " WHERE id = ? AND aad_scope_id IS NOT NULL")
            .params(encryptedSecret, newKeyVersion, JsonCodec.toDb(now), id)
            .update()
        > 0;
  }

  private ProviderCredential map(ResultSet rs, int rowNum) throws SQLException {
    return new ProviderCredential(
        rs.getObject("id", UUID.class),
        rs.getObject("aad_scope_id", UUID.class),
        rs.getObject("provider_id", UUID.class),
        rs.getString("credential_name"),
        BillingMode.valueOf(rs.getString("billing_mode")),
        rs.getBytes("encrypted_secret"),
        rs.getString("masked_secret"),
        rs.getString("encryption_key_version"),
        ValidationStatus.valueOf(rs.getString("validation_status")),
        JsonCodec.toInstant(rs.getObject("last_validated_at", OffsetDateTime.class)),
        rs.getBoolean("enabled"),
        rs.getObject("created_by", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }
}
