package com.yippilo.studio.adapters.persistence.content;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.content.port.NicheRepository;
import com.yippilo.studio.domain.content.Niche;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcNicheRepository implements NicheRepository {

  private static final String COLUMNS = "id, workspace_id, name, description, created_at";

  private final JdbcClient jdbc;

  public JdbcNicheRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Niche> listByWorkspace(UUID workspaceId) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM niches WHERE workspace_id = ? ORDER BY lower(name), id")
        .param(workspaceId)
        .query(this::map)
        .list();
  }

  @Override
  public Optional<Niche> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM niches WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public Optional<Niche> findByWorkspaceAndNameIgnoreCase(UUID workspaceId, String name) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM niches WHERE workspace_id = ? AND lower(name) = lower(?)")
        .params(workspaceId, name)
        .query(this::map)
        .optional();
  }

  @Override
  public void insert(Niche niche) {
    jdbc.sql(
            "INSERT INTO niches (id, workspace_id, name, description, created_at)"
                + " VALUES (?, ?, ?, ?, ?::timestamptz)")
        .params(
            niche.id(),
            niche.workspaceId(),
            niche.name(),
            niche.description(),
            JsonCodec.toDb(niche.createdAt()))
        .update();
  }

  @Override
  public Niche upsertByName(Niche candidate) {
    jdbc.sql(
            "INSERT INTO niches (id, workspace_id, name, description, created_at)"
                + " VALUES (?, ?, ?, ?, ?::timestamptz) ON CONFLICT DO NOTHING")
        .params(
            candidate.id(),
            candidate.workspaceId(),
            candidate.name(),
            candidate.description(),
            JsonCodec.toDb(candidate.createdAt()))
        .update();
    return findByWorkspaceAndNameIgnoreCase(candidate.workspaceId(), candidate.name())
        .orElseThrow(() -> new IllegalStateException("Niche upsert did not persist a row"));
  }

  private Niche map(ResultSet rs, int rowNum) throws SQLException {
    return new Niche(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getString("name"),
        rs.getString("description"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
