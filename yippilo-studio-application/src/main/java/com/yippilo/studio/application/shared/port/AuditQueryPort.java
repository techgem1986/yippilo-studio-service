package com.yippilo.studio.application.shared.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Read side of the append-only audit trail used by the activity feed (T069). */
public interface AuditQueryPort {

  /** One audit record reduced to what the activity feed shows. */
  record ActivityEntry(UUID id, Instant at, String kind, String message) {}

  /** Newest-first audit activity for a workspace. */
  List<ActivityEntry> recent(UUID workspaceId, int limit);
}
