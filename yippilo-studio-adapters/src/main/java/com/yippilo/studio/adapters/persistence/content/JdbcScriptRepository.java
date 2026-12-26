package com.yippilo.studio.adapters.persistence.content;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.content.port.ScriptRepository;
import com.yippilo.studio.domain.content.Script;
import com.yippilo.studio.domain.content.ScriptStatus;
import com.yippilo.studio.domain.content.ScriptVersion;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcScriptRepository implements ScriptRepository {

  private static final String COLUMNS =
      "id, workspace_id, series_id, topic_id, title, body, version, status, word_count,"
          + " estimated_duration_seconds, platform_metadata, created_at, updated_at";
  private static final String VERSION_COLUMNS =
      "id, script_id, version, note, body, word_count, estimated_duration_seconds, created_at";

  private final JdbcClient jdbc;
  private final JsonCodec json = new JsonCodec();

  public JdbcScriptRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(Script script) {
    jdbc.sql(
            "INSERT INTO scripts (id, workspace_id, series_id, topic_id, title, body, version,"
                + " status, word_count, estimated_duration_seconds, platform_metadata, created_at,"
                + " updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::timestamptz,"
                + " ?::timestamptz)")
        .params(
            script.id(),
            script.workspaceId(),
            script.seriesId(),
            script.topicId(),
            script.title(),
            script.body(),
            script.version(),
            script.status().name(),
            script.wordCount(),
            script.estimatedDurationSeconds(),
            json.write(script.platformMetadata()),
            JsonCodec.toDb(script.createdAt()),
            JsonCodec.toDb(script.updatedAt()))
        .update();
  }

  @Override
  public void update(Script script) {
    jdbc.sql(
            "UPDATE scripts SET body = ?, version = ?, status = ?, word_count = ?,"
                + " estimated_duration_seconds = ?, platform_metadata = ?::jsonb,"
                + " updated_at = ?::timestamptz WHERE id = ?")
        .params(
            script.body(),
            script.version(),
            script.status().name(),
            script.wordCount(),
            script.estimatedDurationSeconds(),
            json.write(script.platformMetadata()),
            JsonCodec.toDb(script.updatedAt()),
            script.id())
        .update();
  }

  @Override
  public Optional<Script> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM scripts WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<Script> findByIdForUpdate(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM scripts WHERE id = ? FOR UPDATE")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<Script> findByTopicId(UUID topicId) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM scripts WHERE topic_id = ?")
        .param(topicId)
        .query(this::map)
        .optional();
  }

  @Override
  public List<Script> listByWorkspace(UUID workspaceId, UUID seriesId) {
    if (seriesId == null) {
      return jdbc.sql(
              "SELECT "
                  + COLUMNS
                  + " FROM scripts WHERE workspace_id = ? ORDER BY updated_at DESC, id")
          .param(workspaceId)
          .query(this::map)
          .list();
    }
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + " FROM scripts WHERE workspace_id = ? AND series_id = ?"
                + " ORDER BY updated_at DESC, id")
        .params(workspaceId, seriesId)
        .query(this::map)
        .list();
  }

  @Override
  public void insertVersion(ScriptVersion version) {
    jdbc.sql(
            "INSERT INTO script_versions (id, script_id, version, note, body, word_count,"
                + " estimated_duration_seconds, created_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?::timestamptz)")
        .params(
            version.id(),
            version.scriptId(),
            version.version(),
            version.note(),
            version.body(),
            version.wordCount(),
            version.estimatedDurationSeconds(),
            JsonCodec.toDb(version.createdAt()))
        .update();
  }

  @Override
  public List<ScriptVersion> listVersions(UUID scriptId) {
    return jdbc.sql(
            "SELECT "
                + VERSION_COLUMNS
                + " FROM script_versions WHERE script_id = ? ORDER BY version ASC")
        .param(scriptId)
        .query(this::mapVersion)
        .list();
  }

  private Script map(ResultSet rs, int rowNum) throws SQLException {
    return new Script(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getObject("series_id", UUID.class),
        rs.getObject("topic_id", UUID.class),
        rs.getString("title"),
        rs.getString("body"),
        rs.getInt("version"),
        ScriptStatus.parse(rs.getString("status")),
        rs.getInt("word_count"),
        rs.getInt("estimated_duration_seconds"),
        json.readMap(rs.getString("platform_metadata")),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }

  private ScriptVersion mapVersion(ResultSet rs, int rowNum) throws SQLException {
    return new ScriptVersion(
        rs.getObject("id", UUID.class),
        rs.getObject("script_id", UUID.class),
        rs.getInt("version"),
        rs.getString("note"),
        rs.getString("body"),
        rs.getInt("word_count"),
        rs.getInt("estimated_duration_seconds"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
