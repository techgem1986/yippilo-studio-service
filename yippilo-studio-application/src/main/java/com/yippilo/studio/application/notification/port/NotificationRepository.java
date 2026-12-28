package com.yippilo.studio.application.notification.port;

import com.yippilo.studio.domain.notification.Notification;
import java.util.List;
import java.util.UUID;

/** Persistence port for workspace notifications (FR-AUTO-012). */
public interface NotificationRepository {

  Notification insert(Notification notification);

  /** Newest-first notifications for a workspace, optionally only unread ones. */
  List<Notification> listByWorkspace(UUID workspaceId, boolean unreadOnly, int limit);

  /** Marks every unread notification of the workspace as read; returns how many changed. */
  int markAllRead(UUID workspaceId);
}
