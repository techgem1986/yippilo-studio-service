package com.yippilo.studio.application.notification;

import com.yippilo.studio.application.notification.port.NotificationRepository;
import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.domain.notification.Notification;
import com.yippilo.studio.domain.notification.NotificationLevel;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Persisted user notifications (FR-AUTO-012). Automation failures and pauses write here so an
 * operator sees an actionable record after a refresh; reads are user-membership scoped.
 */
public final class NotificationService {

  private static final int MAX_LISTED = 100;

  private final NotificationRepository repository;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public NotificationService(
      NotificationRepository repository, IdGenerator idGenerator, Clock clock) {
    this.repository = repository;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<Notification> list(UUID actorUserId, UUID userId, boolean unreadOnly) {
    OwnerGuard.requireOwner(userId, actorUserId);
    return repository.listByUser(userId, unreadOnly, MAX_LISTED);
  }

  public int markAllRead(UUID actorUserId, UUID userId) {
    OwnerGuard.requireOwner(userId, actorUserId);
    return repository.markAllRead(userId);
  }

  /** Records a notification for a user; callers are server-side workflows, not end users. */
  public Notification notify(UUID userId, NotificationLevel level, String title, String body) {
    Notification notification =
        new Notification(idGenerator.nextId(), userId, level, title, body, false, clock.instant());
    return repository.insert(notification);
  }
}
