package com.yippilo.studio.adapters.persistence.provider;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.domain.provider.AuthType;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import com.yippilo.studio.domain.provider.Provider;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Platform-wide AI provider registry (V020 removed the per-workspace provider ownership). */
@Repository
public class JdbcProviderRepository implements ProviderRepository {

  private static final String COLUMNS =
      "id, provider_code, provider_name, vendor, base_url, auth_type, enabled,"
          + " custom_endpoint, supported_capabilities, health, health_latency_ms, health_checked_at,"
          + " health_detail, created_at";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcProviderRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Provider> findAll() {
    return jdbc.sql("SELECT " + COLUMNS + " FROM ai_providers ORDER BY provider_name, id")
        .query(this::map)
        .list();
  }

  @Override
  public Optional<Provider> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM ai_providers WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<Provider> findByCode(String providerCode) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM ai_providers WHERE provider_code = ?")
        .param(providerCode)
        .query(this::map)
        .optional();
  }

  @Override
  public boolean existsByCode(String providerCode) {
    return Boolean.TRUE.equals(
        jdbc.sql("SELECT EXISTS (SELECT 1 FROM ai_providers WHERE provider_code = ?)")
            .param(providerCode)
            .query(Boolean.class)
            .single());
  }

  @Override
  public void insert(Provider provider) {
    jdbc.sql(
            "INSERT INTO ai_providers (id, provider_code, provider_name, vendor,"
                + " base_url, auth_type, enabled, custom_endpoint, supported_capabilities, health,"
                + " health_latency_ms, health_checked_at, health_detail, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?::timestamptz, ?,"
                + " ?::timestamptz, ?::timestamptz)")
        .params(
            provider.id(),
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
                + " updated_at = now() WHERE id = ?")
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
            provider.id())
        .update();
  }

  @Override
  public boolean deleteById(UUID id) {
    return jdbc.sql("DELETE FROM ai_providers WHERE id = ?").param(id).update() > 0;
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
