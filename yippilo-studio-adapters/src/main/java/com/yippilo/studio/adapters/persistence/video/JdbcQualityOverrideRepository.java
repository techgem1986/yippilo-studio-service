package com.yippilo.studio.adapters.persistence.video;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.video.port.QualityOverrideRepository;
import com.yippilo.studio.domain.video.QualityOverride;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** JDBC storage for the audited quality-gate overrides (V025, P3.3). */
@Repository
public class JdbcQualityOverrideRepository implements QualityOverrideRepository {

  private static final String SELECT =
      "SELECT id, user_id, video_project_id, render_id, report_check_version, blocking_codes,"
          + " reason, created_by, created_at FROM quality_gate_overrides";

  private final JdbcClient jdbc;

  public JdbcQualityOverrideRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<QualityOverride> findByRenderId(UUID renderId) {
    return jdbc.sql(SELECT + " WHERE render_id = ?").param(renderId).query(this::map).optional();
  }

  @Override
  public void insert(QualityOverride override) {
    jdbc.sql(
            "INSERT INTO quality_gate_overrides (id, user_id, video_project_id, render_id,"
                + " report_check_version, blocking_codes, reason, created_by, created_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz)")
        .params(
            override.id(),
            override.userId(),
            override.videoProjectId(),
            override.renderId(),
            override.reportCheckVersion(),
            override.blockingCodes(),
            override.reason(),
            override.createdBy(),
            JsonCodec.toDb(override.createdAt()))
        .update();
  }

  private QualityOverride map(ResultSet rs, int row) throws SQLException {
    return new QualityOverride(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getObject("video_project_id", UUID.class),
        rs.getObject("render_id", UUID.class),
        rs.getString("report_check_version"),
        rs.getString("blocking_codes"),
        rs.getString("reason"),
        rs.getObject("created_by", UUID.class),
        JsonCodec.toInstant(rs.getObject("created_at", java.time.OffsetDateTime.class)));
  }
}
