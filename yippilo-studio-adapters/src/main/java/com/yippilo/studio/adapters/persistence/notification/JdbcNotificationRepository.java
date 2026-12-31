package com.yippilo.studio.adapters.persistence.notification;

import com.yippilo.studio.adapters.persistence.support.JsonCodec;
import com.yippilo.studio.application.notification.port.NotificationRepository;
import com.yippilo.studio.domain.notification.Notification;
import com.yippilo.studio.domain.notification.NotificationLevel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Explicit SQL adapter for persisted user notifications (FR-AUTO-012). */
@Repository
public class JdbcNotificationRepository implements NotificationRepository {

  private static final String COLUMNS = "id, user_id, level, title, body, read, created_at";

  private final JdbcClient jdbc;

  public JdbcNotificationRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Notification insert(Notification notification) {
    jdbc.sql(
            "INSERT INTO notifications (id, user_id, level, title, body, read, created_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?::timestamptz)")
        .params(
            notification.id(),
            notification.userId(),
            notification.level().name(),
            notification.title(),
            notification.body(),
            notification.read(),
            JsonCodec.toDb(notification.createdAt()))
        .update();
    return notification;
  }

  @Override
  public List<Notification> listByUser(UUID userId, boolean unreadOnly, int limit) {
    String sql =
        "SELECT "
            + COLUMNS
            + " FROM notifications WHERE user_id = ?"
            + (unreadOnly ? " AND read = FALSE" : "")
            + " ORDER BY created_at DESC, id LIMIT ?";
    return jdbc.sql(sql).params(userId, Math.max(1, limit)).query(this::map).list();
  }

  @Override
  public int markAllRead(UUID userId) {
    return jdbc.sql("UPDATE notifications SET read = TRUE WHERE user_id = ? AND read = FALSE")
        .param(userId)
        .update();
  }

  private Notification map(ResultSet rs, int rowNum) throws SQLException {
    return new Notification(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        NotificationLevel.valueOf(rs.getString("level")),
        rs.getString("title"),
        rs.getString("body"),
        rs.getBoolean("read"),
        JsonCodec.toInstant(rs.getObject("created_at", OffsetDateTime.class)));
  }
}
