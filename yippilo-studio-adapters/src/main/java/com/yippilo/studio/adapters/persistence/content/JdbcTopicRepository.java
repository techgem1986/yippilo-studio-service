package com.yippilo.studio.adapters.persistence.content;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.content.port.TopicRepository;
import com.yippilo.studio.domain.content.Topic;
import com.yippilo.studio.domain.content.TopicStatus;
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
public class JdbcTopicRepository implements TopicRepository {

  private static final String COLUMNS =
      "id, workspace_id, series_id, title, angle, score, status, created_at";

  private final JdbcClient jdbc;

  public JdbcTopicRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Topic> listBySeries(UUID seriesId) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM topics WHERE series_id = ? ORDER BY created_at DESC, id")
        .param(seriesId)
        .query(this::map)
        .list();
  }

  @Override
  public Optional<Topic> findById(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM topics WHERE id = ?")
        .param(id)
        .query(this::map)
        .optional();
  }

  @Override
  public List<Topic> insertIgnoreDuplicates(List<Topic> topics) {
    List<Topic> inserted = new ArrayList<>();
    for (Topic topic : topics) {
      int updated =
          jdbc.sql(
                  "INSERT INTO topics (id, workspace_id, series_id, title, angle, score, status,"
                      + " created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?::timestamptz)"
                      + " ON CONFLICT DO NOTHING")
              .params(
                  topic.id(),
                  topic.workspaceId(),
                  topic.seriesId(),
                  topic.title(),
                  topic.angle(),
                  topic.score(),
                  topic.status().name(),
                  JsonCodec.toDb(topic.createdAt()))
              .update();
      if (updated > 0) {
        inserted.add(topic);
      }
    }
    return inserted;
  }

  @Override
  public boolean updateStatus(UUID id, TopicStatus status) {
    return jdbc.sql("UPDATE topics SET status = ? WHERE id = ?").params(status.name(), id).update()
        > 0;
  }

  @Override
  public int clearSelectedInSeries(UUID seriesId, UUID exceptTopicId) {
    if (exceptTopicId == null) {
      return jdbc.sql(
              "UPDATE topics SET status = 'IDEA' WHERE series_id = ? AND status = 'SELECTED'")
          .param(seriesId)
          .update();
    }
    return jdbc.sql(
            "UPDATE topics SET status = 'IDEA' WHERE series_id = ? AND status = 'SELECTED'"
                + " AND id <> ?")
        .params(seriesId, exceptTopicId)
        .update();
  }

  private Topic map(ResultSet rs, int rowNum) throws SQLException {
    return new Topic(
        rs.getObject("id", UUID.class),
        rs.getObject("workspace_id", UUID.class),
        rs.getObject("series_id", UUID.class),
        rs.getString("title"),
        rs.getString("angle"),
        rs.getInt("score"),
        TopicStatus.parse(rs.getString("status")),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
