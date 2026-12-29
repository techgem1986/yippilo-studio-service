package com.yippilo.studio.adapters.persistence.provider;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.domain.provider.AuthType;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import com.yippilo.studio.domain.provider.Provider;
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
public class JdbcProviderRepository implements ProviderRepository {

  private static final String COLUMNS =
      "id, workspace_id, provider_code, provider_name, vendor, base_url, auth_type, enabled,"
          + " custom_endpoint, supported_capabilities, health, health_latency_ms, health_checked_at,"
          + " health_detail, created_at";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcProviderRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Provider> findAllForWorkspace(UUID workspaceId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM ai_providers WHERE workspace_id = ?"
                + " ORDER BY provider_name, id")
        .param(workspaceId)
        .query(this::map)
        .list();
  }

  @Override
  public Optional<Provider> findById(UUID workspaceId, UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM ai_providers WHERE workspace_id = ? AND id = ?")
        .params(workspaceId, id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<Provider> findByCode(UUID workspaceId, String providerCode) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM ai_providers WHERE workspace_id = ? AND provider_code = ?")
        .params(workspaceId, providerCode)
        .query(this::map)
        .optional();
  }

  @Override
  public boolean existsByCode(UUID workspaceId, String providerCode) {
    return Boolean.TRUE.equals(
        jdbc.sql(
                "SELECT EXISTS (SELECT 1 FROM ai_providers"
                    + " WHERE workspace_id = ? AND provider_code = ?)")
            .params(workspaceId, providerCode)
            .query(Boolean.class)
            .single());
  }

  @Override
  public void insert(Provider provider) {
    jdbc.sql(
            "INSERT INTO ai_providers (id, workspace_id, provider_code, provider_name, vendor,"
                + " base_url, auth_type, enabled, custom_endpoint, supported_capabilities, health,"
                + " health_latency_ms, health_checked_at, health_detail, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?::timestamptz, ?,"
                + " ?::timestamptz, ?::timestamptz)")
        .params(
            provider.id(),
            provider.workspaceId(),
            provider.providerCode(),
            provider.providerName(),
            provider.vendor(),
            provider.baseUrl(),
            provider.authType().name(),
            provider.enabled(),
            provider.customEndpoint(),
            capabilitiesJson(provider),
            provider.health().name(),
            provider.healthLatencyMs(),
            JsonCodec.toDb(provider.healthCheckedAt()),
            provider.healthDetail(),
            JsonCodec.toDb(provider.createdAt()),
            JsonCodec.toDb(provider.createdAt()))
        .update();
  }

  @Override
  public void update(Provider provider) {
    jdbc.sql(
            "UPDATE ai_providers SET provider_name = ?, vendor = ?, base_url = ?, auth_type = ?,"
                + " enabled = ?, custom_endpoint = ?, supported_capabilities = ?::jsonb, health = ?,"
                + " health_latency_ms = ?, health_checked_at = ?::timestamptz, health_detail = ?,"
                + " updated_at = now() WHERE workspace_id = ? AND id = ?")
        .params(
            provider.providerName(),
            provider.vendor(),
            provider.baseUrl(),
            provider.authType().name(),
            provider.enabled(),
            provider.customEndpoint(),
            capabilitiesJson(provider),
            provider.health().name(),
            provider.healthLatencyMs(),
            JsonCodec.toDb(provider.healthCheckedAt()),
            provider.healthDetail(),
            provider.workspaceId(),
            provider.id())
        .update();
  }

  @Override
  public boolean deleteById(UUID workspaceId, UUID id) {
    return jdbc.sql("DELETE FROM ai_providers WHERE workspace_id = ? AND id = ?")
            .params(workspaceId, id)
            .update()
        > 0;
  }

  @Override
  public boolean existsRemoval(UUID workspaceId, String providerCode) {
    return Boolean.TRUE.equals(
        jdbc.sql(
                "SELECT EXISTS (SELECT 1 FROM provider_catalog_removals"
                    + " WHERE workspace_id = ? AND provider_code = ?)")
            .params(workspaceId, providerCode)
            .query(Boolean.class)
            .single());
  }

  @Override
  public void recordRemoval(UUID workspaceId, String providerCode, Instant now) {
    jdbc.sql(
            "INSERT INTO provider_catalog_removals (workspace_id, provider_code, removed_at)"
                + " VALUES (?, ?, ?::timestamptz)"
                + " ON CONFLICT (workspace_id, provider_code)"
                + " DO UPDATE SET removed_at = EXCLUDED.removed_at")
        .params(workspaceId, providerCode, JsonCodec.toDb(now))
        .update();
  }

  @Override
  public void clearRemoval(UUID workspaceId, String providerCode) {
    jdbc.sql(
            "DELETE FROM provider_catalog_removals"
                + " WHERE workspace_id = ? AND provider_code = ?")
        .params(workspaceId, providerCode)
        .update();
  }

  private String capabilitiesJson(Provider provider) {
    return json.write(provider.supportedCapabilities().stream().map(Enum::name).toList());
  }

  private Provider map(ResultSet rs, int rowNum) throws SQLException {
    List<Capability> capabilities =
        json.readStringList(rs.getString("supported_capabilities")).stream()
            .map(value -> Capability.valueOf(value))
            .toList();
    return new Provider(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getString("provider_code"),
        rs.getString("provider_name"),
        rs.getString("vendor"),
        rs.getString("base_url"),
        AuthType.valueOf(rs.getString("auth_type")),
        rs.getBoolean("enabled"),
        rs.getBoolean("custom_endpoint"),
        capabilities,
        HealthStatus.valueOf(rs.getString("health")),
        (Integer) rs.getObject("health_latency_ms"),
        JsonCodec.toInstant(rs.getObject("health_checked_at", OffsetDateTime.class)),
        rs.getString("health_detail"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
