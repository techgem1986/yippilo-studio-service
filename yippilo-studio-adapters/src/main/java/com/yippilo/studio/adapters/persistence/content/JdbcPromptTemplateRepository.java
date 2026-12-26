package com.yippilo.studio.adapters.persistence.content;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.content.port.PromptTemplateRepository;
import com.yippilo.studio.domain.content.PromptKind;
import com.yippilo.studio.domain.content.PromptTemplate;
import com.yippilo.studio.domain.content.PromptTemplateVersion;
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
public class JdbcPromptTemplateRepository implements PromptTemplateRepository {

  private static final String TEMPLATE_COLUMNS =
      "id, workspace_id, template_key, kind, active_version, created_at, updated_at";
  private static final String VERSION_COLUMNS =
      "id, template_id, version, content, created_by, created_at";

  private final JdbcClient jdbc;

  public JdbcPromptTemplateRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<PromptTemplate> listByWorkspace(UUID workspaceId) {
    return jdbc.sql(
            "SELECT "
                + TEMPLATE_COLUMNS
                + " FROM prompt_templates WHERE workspace_id = ? ORDER BY template_key")
        .param(workspaceId)
        .query(this::mapTemplate)
        .list();
  }

  @Override
  public Optional<PromptTemplate> findByWorkspaceAndKey(UUID workspaceId, String templateKey) {
    return jdbc.sql(
            "SELECT "
                + TEMPLATE_COLUMNS
                + " FROM prompt_templates WHERE workspace_id = ? AND template_key = ?")
        .params(workspaceId, templateKey)
        .query(this::mapTemplate)
        .optional();
  }

  @Override
  public Optional<PromptTemplate> findByWorkspaceAndKeyForUpdate(
      UUID workspaceId, String templateKey) {
    return jdbc.sql(
            "SELECT "
                + TEMPLATE_COLUMNS
                + " FROM prompt_templates WHERE workspace_id = ? AND template_key = ? FOR UPDATE")
        .params(workspaceId, templateKey)
        .query(this::mapTemplate)
        .optional();
  }

  @Override
  public boolean insertWithFirstVersionIfAbsent(
      PromptTemplate template, PromptTemplateVersion version) {
    int inserted =
        jdbc.sql(
                "INSERT INTO prompt_templates (id, workspace_id, template_key, kind,"
                    + " active_version, created_at, updated_at) VALUES (?, ?, ?, ?, ?,"
                    + " ?::timestamptz, ?::timestamptz)"
                    + " ON CONFLICT (workspace_id, template_key) DO NOTHING")
            .params(
                template.id(),
                template.workspaceId(),
                template.templateKey(),
                template.kind().name(),
                template.activeVersion(),
                JsonCodec.toDb(template.createdAt()),
                JsonCodec.toDb(template.updatedAt()))
            .update();
    if (inserted == 0) {
      return false;
    }
    jdbc.sql(
            "INSERT INTO prompt_versions (id, template_id, version, content, created_by,"
                + " created_at) VALUES (?, ?, ?, ?, ?::uuid, ?::timestamptz)"
                + " ON CONFLICT (template_id, version) DO NOTHING")
        .params(
            version.id(),
            version.templateId(),
            version.version(),
            version.content(),
            version.createdBy(),
            JsonCodec.toDb(version.createdAt()))
        .update();
    return true;
  }

  @Override
  public void insert(PromptTemplate template) {
    jdbc.sql(
            "INSERT INTO prompt_templates (id, workspace_id, template_key, kind, active_version,"
                + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz)")
        .params(
            template.id(),
            template.workspaceId(),
            template.templateKey(),
            template.kind().name(),
            template.activeVersion(),
            JsonCodec.toDb(template.createdAt()),
            JsonCodec.toDb(template.updatedAt()))
        .update();
  }

  @Override
  public void updateActiveVersion(UUID id, int activeVersion, Instant now) {
    jdbc.sql(
            "UPDATE prompt_templates SET active_version = ?, updated_at = ?::timestamptz"
                + " WHERE id = ?")
        .params(activeVersion, JsonCodec.toDb(now), id)
        .update();
  }

  @Override
  public void insertVersion(PromptTemplateVersion version) {
    jdbc.sql(
            "INSERT INTO prompt_versions (id, template_id, version, content, created_by,"
                + " created_at) VALUES (?, ?, ?, ?, ?::uuid, ?::timestamptz)")
        .params(
            version.id(),
            version.templateId(),
            version.version(),
            version.content(),
            version.createdBy(),
            JsonCodec.toDb(version.createdAt()))
        .update();
  }

  @Override
  public List<PromptTemplateVersion> listVersions(UUID templateId) {
    return jdbc.sql(
            "SELECT "
                + VERSION_COLUMNS
                + " FROM prompt_versions WHERE template_id = ? ORDER BY version ASC")
        .param(templateId)
        .query(this::mapVersion)
        .list();
  }

  @Override
  public Optional<PromptTemplateVersion> findVersion(UUID templateId, int version) {
    return jdbc.sql(
            "SELECT "
                + VERSION_COLUMNS
                + " FROM prompt_versions WHERE template_id = ? AND version = ?")
        .params(templateId, version)
        .query(this::mapVersion)
        .optional();
  }

  private PromptTemplate mapTemplate(ResultSet rs, int rowNum) throws SQLException {
    return new PromptTemplate(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getString("template_key"),
        PromptKind.parse(rs.getString("kind")),
        rs.getInt("active_version"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)),
        JsonCodec.toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
  }

  private PromptTemplateVersion mapVersion(ResultSet rs, int rowNum) throws SQLException {
    return new PromptTemplateVersion(
        rs.getObject("id", UUID.class),
        rs.getObject("template_id", UUID.class),
        rs.getInt("version"),
        rs.getString("content"),
        rs.getObject("created_by", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
