package com.yippilo.studio.application.notification;

import com.yippilo.studio.application.notification.port.NotificationRepository;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.notification.Notification;
import com.yippilo.studio.domain.notification.NotificationLevel;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Persisted workspace notifications (FR-AUTO-012). Automation failures and pauses write here so an
 * operator sees an actionable record after a refresh; reads are workspace-membership scoped.
 */
public final class NotificationService {

  private static final int MAX_LISTED = 100;

  private final NotificationRepository repository;
  private final WorkspaceService workspaceService;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public NotificationService(
      NotificationRepository repository,
      WorkspaceService workspaceService,
      IdGenerator idGenerator,
      Clock clock) {
    this.repository = repository;
    this.workspaceService = workspaceService;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<Notification> list(UUID actorUserId, UUID workspaceId, boolean unreadOnly) {
    workspaceService.get(workspaceId, actorUserId);
    return repository.listByWorkspace(workspaceId, unreadOnly, MAX_LISTED);
  }

  public int markAllRead(UUID actorUserId, UUID workspaceId) {
    workspaceService.get(workspaceId, actorUserId);
    return repository.markAllRead(workspaceId);
  }

  /** Records a notification for a workspace; callers are server-side workflows, not end users. */
  public Notification notify(UUID workspaceId, NotificationLevel level, String title, String body) {
    Notification notification =
        new Notification(
            idGenerator.nextId(), workspaceId, level, title, body, false, clock.instant());
    return repository.insert(notification);
  }
}
