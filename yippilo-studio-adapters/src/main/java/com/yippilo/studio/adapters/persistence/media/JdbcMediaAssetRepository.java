package com.yippilo.studio.adapters.persistence.media;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.domain.media.AssetSource;
import com.yippilo.studio.domain.media.MediaAsset;
import com.yippilo.studio.domain.media.MediaAssetVersion;
import com.yippilo.studio.domain.media.MediaKind;
import com.yippilo.studio.domain.provider.CostType;
import com.yippilo.studio.domain.shared.PageResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcMediaAssetRepository implements MediaAssetRepository {

  private static final String COLUMNS =
      "id, workspace_id, kind, label, prompt, provider_id, model_id, source, licensing,"
          + " attribution, provenance, content_type, size_bytes, width, height, duration_seconds,"
          + " cost_usd, cost_type, current_version, series_id, script_id, scene_id, created_by,"
          + " created_at, updated_at";
  private static final String VERSION_COLUMNS =
      "id, asset_id, version, object_key, content_type, size_bytes, checksum_sha256, provenance,"
          + " licensing, attribution, metadata, created_by, created_at";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcMediaAssetRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(MediaAsset asset) {
    jdbc.sql(
            "INSERT INTO media_assets (id, workspace_id, kind, label, prompt, provider_id, model_id,"
                + " source, licensing, attribution, provenance, content_type, size_bytes, width,"
                + " height, duration_seconds, cost_usd, cost_type, current_version, series_id,"
                + " script_id, scene_id, created_by, created_at, updated_at) VALUES (?, ?, ?, ?, ?,"
                + " ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz,"
                + " ?::timestamptz)")
        .params(
            asset.id(),
            asset.workspaceId(),
            asset.kind().name(),
            asset.label(),
            asset.prompt(),
            asset.providerId(),
            asset.modelId(),
            asset.source().name(),
            asset.licensing(),
            asset.attribution(),
            asset.provenance(),
            asset.contentType(),
            asset.sizeBytes(),
            asset.width(),
            asset.height(),
            asset.durationSeconds(),
            asset.costUsd(),
            asset.costType().name(),
            asset.currentVersion(),
            asset.seriesId(),
            asset.scriptId(),
            asset.sceneId(),
            asset.createdBy(),
            JsonCodec.toDb(asset.createdAt()),
            JsonCodec.toDb(asset.updatedAt()))
        .update();
  }

  @Override
  public void update(MediaAsset asset) {
    jdbc.sql(
            "UPDATE media_assets SET label = ?, prompt = ?, licensing = ?, attribution = ?,"
                + " provenance = ?, content_type = ?, size_bytes = ?, width = ?, height = ?,"
                + " duration_seconds = ?, cost_usd = ?, cost_type = ?, current_version = ?,"
                + " updated_at = ?::timestamptz WHERE id = ?")
        .params(
            asset.label(),
            asset.prompt(),
            asset.licensing(),
            asset.attribution(),
            asset.provenance(),
            asset.contentType(),
            asset.sizeBytes(),
            asset.width(),
            asset.height(),
            asset.durationSeconds(),
            asset.costUsd(),
            asset.costType().name(),
            asset.currentVersion(),
            JsonCodec.toDb(asset.updatedAt()),
            asset.id())
        .update();
  }

  @Override
  public Optional<MediaAsset> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM media_assets WHERE id = ?")
        .param(id)
        .query(this::mapAsset)
        .optional();
  }

  @Override
  public Optional<MediaAsset> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM media_assets WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::mapAsset)
        .optional();
  }

  @Override
  public PageResult<MediaAsset> listByWorkspace(
      UUID workspaceId,
      MediaKind kind,
      UUID seriesId,
      UUID scriptId,
      String query,
      int page,
      int size) {
    StringBuilder where = new StringBuilder(" WHERE workspace_id = ?");
    List<Object> filters = new ArrayList<>();
    filters.add(workspaceId);
    if (kind != null) {
      where.append(" AND kind = ?");
      filters.add(kind.name());
    }
    if (seriesId != null) {
      where.append(" AND series_id = ?");
      filters.add(seriesId);
    }
    if (scriptId != null) {
      where.append(" AND script_id = ?");
      filters.add(scriptId);
    }
    if (query != null) {
      String pattern = "%" + escapeLike(query) + "%";
      where.append(" AND (label ILIKE ? ESCAPE '\\' OR prompt ILIKE ? ESCAPE '\\')");
      filters.add(pattern);
      filters.add(pattern);
    }
    Long total =
        jdbc.sql("SELECT COUNT(*) FROM media_assets" + where)
            .params(filters.toArray())
            .query(Long.class)
            .single();
    List<Object> pageParams = new ArrayList<>(filters);
    pageParams.add(size);
    pageParams.add((long) page * size);
    List<MediaAsset> items =
        jdbc.sql(
                "SELECT "
                    + COLUMNS
                    + " FROM media_assets"
                    + where
                    + " ORDER BY created_at DESC, id LIMIT ? OFFSET ?")
            .params(pageParams.toArray())
            .query(this::mapAsset)
            .list();
    return new PageResult<>(items, page, size, total == null ? 0 : total);
  }

  @Override
  public boolean deleteById(UUID id) {
    return jdbc.sql("DELETE FROM media_assets WHERE id = ?").param(id).update() > 0;
  }

  @Override
  public void insertVersion(MediaAssetVersion version) {
    jdbc.sql(
            "INSERT INTO media_asset_versions (id, asset_id, version, object_key, content_type,"
                + " size_bytes, checksum_sha256, provenance, licensing, attribution, metadata,"
                + " created_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?,"
                + " ?::timestamptz)")
        .params(
            version.id(),
            version.assetId(),
            version.version(),
            version.objectKey(),
            version.contentType(),
            version.sizeBytes(),
            version.checksumSha256(),
            version.provenance(),
            version.licensing(),
            version.attribution(),
            json.write(version.metadata()),
            version.createdBy(),
            JsonCodec.toDb(version.createdAt()))
        .update();
  }

  @Override
  public List<MediaAssetVersion> listVersions(UUID assetId) {
    return jdbc.sql(
            "SELECT "
                + VERSION_COLUMNS
                + " FROM media_asset_versions WHERE asset_id = ? ORDER BY version DESC")
        .param(assetId)
        .query(this::mapVersion)
        .list();
  }

  @Override
  public Optional<MediaAssetVersion> findVersion(UUID assetId, int version) {
    return jdbc.sql(
            "SELECT "
                + VERSION_COLUMNS
                + " FROM media_asset_versions WHERE asset_id = ? AND version = ?")
        .params(assetId, version)
        .query(this::mapVersion)
        .optional();
  }

  private MediaAsset mapAsset(ResultSet rs, int rowNum) throws SQLException {
    return new MediaAsset(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        MediaKind.valueOf(rs.getString("kind")),
        rs.getString("label"),
        rs.getString("prompt"),
        rs.getObject("provider_id", UUID.class),
        rs.getObject("model_id", UUID.class),
        AssetSource.valueOf(rs.getString("source")),
        rs.getString("licensing"),
        rs.getString("attribution"),
        rs.getString("provenance"),
        rs.getString("content_type"),
        rs.getLong("size_bytes"),
        rs.getObject("width", Integer.class),
        rs.getObject("height", Integer.class),
        rs.getBigDecimal("duration_seconds"),
        rs.getBigDecimal("cost_usd"),
        CostType.valueOf(rs.getString("cost_type")),
        rs.getInt("current_version"),
        rs.getObject("series_id", UUID.class),
        rs.getObject("script_id", UUID.class),
        rs.getObject("scene_id", UUID.class),
        rs.getObject("created_by", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }

  private MediaAssetVersion mapVersion(ResultSet rs, int rowNum) throws SQLException {
    return new MediaAssetVersion(
        rs.getObject("id", UUID.class),
        rs.getObject("asset_id", UUID.class),
        rs.getInt("version"),
        rs.getString("object_key"),
        rs.getString("content_type"),
        rs.getLong("size_bytes"),
        rs.getString("checksum_sha256"),
        rs.getString("provenance"),
        rs.getString("licensing"),
        rs.getString("attribution"),
        json.readMap(rs.getString("metadata")),
        rs.getObject("created_by", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }

  private static String escapeLike(String value) {
    return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
  }
}
