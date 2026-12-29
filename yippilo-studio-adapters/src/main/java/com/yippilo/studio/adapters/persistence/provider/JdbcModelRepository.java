package com.yippilo.studio.adapters.persistence.provider;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.provider.port.ModelRepository;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.ProviderModel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcModelRepository implements ModelRepository {

  private static final String COLUMNS =
      "id, workspace_id, provider_id, external_model_id, display_name, model_type, capabilities,"
          + " capabilities_source, pricing_metadata, enabled, latency_ms, discovered_at";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcModelRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<ProviderModel> listByWorkspace(UUID workspaceId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM provider_models WHERE workspace_id = ?"
                + " ORDER BY provider_id, display_name, id")
        .param(workspaceId)
        .query(this::map)
        .list();
  }

  @Override
  public List<ProviderModel> listByProvider(UUID workspaceId, UUID providerId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM provider_models WHERE workspace_id = ? AND provider_id = ?"
                + " ORDER BY display_name, id")
        .params(workspaceId, providerId)
        .query(this::map)
        .list();
  }

  @Override
  public List<ProviderModel> listByIds(UUID workspaceId, Collection<UUID> ids) {
    if (ids == null || ids.isEmpty()) {
      return List.of();
    }
    List<UUID> unique = ids.stream().distinct().toList();
    String placeholders = String.join(", ", java.util.Collections.nCopies(unique.size(), "?"));
    List<Object> params = new ArrayList<>();
    params.add(workspaceId);
    params.addAll(unique);
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM provider_models WHERE workspace_id = ? AND id IN ("
                + placeholders
                + ")")
        .params(params)
        .query(this::map)
        .list();
  }

  @Override
  public Optional<ProviderModel> findById(UUID workspaceId, UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM provider_models WHERE workspace_id = ? AND id = ?")
        .params(workspaceId, id)
        .query(this::map)
        .optional();
  }

  @Override
  public void upsertDiscovered(UUID workspaceId, UUID providerId, List<ProviderModel> models) {
    for (ProviderModel model : models) {
      jdbc.sql(
              "INSERT INTO provider_models (id, workspace_id, provider_id, external_model_id,"
                  + " display_name, model_type, capabilities, capabilities_source, pricing_metadata,"
                  + " enabled, latency_ms, discovered_at, updated_at) VALUES (?, ?, ?, ?, ?, ?,"
                  + " ?::jsonb, ?, ?::jsonb, ?, ?, ?::timestamptz, now())"
                  + " ON CONFLICT (workspace_id, provider_id, external_model_id) DO UPDATE SET"
                  + " display_name = EXCLUDED.display_name, model_type = EXCLUDED.model_type,"
                  + " capabilities = EXCLUDED.capabilities,"
                  + " capabilities_source = EXCLUDED.capabilities_source,"
                  + " pricing_metadata = EXCLUDED.pricing_metadata,"
                  + " latency_ms = EXCLUDED.latency_ms, updated_at = now()")
          .params(
              model.id(),
              workspaceId,
              providerId,
              model.externalModelId(),
              model.displayName(),
              model.modelType().name(),
              capabilitiesJson(model),
              model.capabilitiesSource().name(),
              json.write(model.pricing()),
              model.enabled(),
              model.latencyMs(),
              JsonCodec.toDb(model.discoveredAt()))
          .update();
    }
  }

  @Override
  public void updateEnabled(UUID workspaceId, UUID id, boolean enabled, Instant now) {
    jdbc.sql(
            "UPDATE provider_models SET enabled = ?, updated_at = ?::timestamptz"
                + " WHERE workspace_id = ? AND id = ?")
        .params(enabled, JsonCodec.toDb(now), workspaceId, id)
        .update();
  }

  @Override
  public void updateCapabilities(
      UUID workspaceId, UUID id, Capability modelType, List<Capability> capabilities, Instant now) {
    jdbc.sql(
            "UPDATE provider_models SET model_type = ?, capabilities = ?::jsonb,"
                + " capabilities_source = 'CONFIGURED', updated_at = ?::timestamptz"
                + " WHERE workspace_id = ? AND id = ?")
        .params(
            modelType.name(),
            json.write(capabilities.stream().map(Enum::name).toList()),
            JsonCodec.toDb(now),
            workspaceId,
            id)
        .update();
  }

  private String capabilitiesJson(ProviderModel model) {
    return json.write(model.capabilities().stream().map(Enum::name).toList());
  }

  private ProviderModel map(ResultSet rs, int rowNum) throws SQLException {
    List<Capability> capabilities =
        json.readStringList(rs.getString("capabilities")).stream()
            .map(Capability::valueOf)
            .toList();
    Map<String, Object> pricing = json.readMap(rs.getString("pricing_metadata"));
    return new ProviderModel(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getObject("provider_id", UUID.class),
        rs.getString("external_model_id"),
        rs.getString("display_name"),
        Capability.valueOf(rs.getString("model_type")),
        capabilities,
        CapabilitiesSource.valueOf(rs.getString("capabilities_source")),
        pricing,
        rs.getBoolean("enabled"),
        (Integer) rs.getObject("latency_ms"),
        JsonCodec.toInstant(rs.getObject("discovered_at", OffsetDateTime.class)));
  }
}
