package com.yippilo.studio.application.settings.port;

import java.util.UUID;

/** Development-only workspace data reset boundary (T072). */
public interface DevelopmentResetPort {

  /** Counts of removed rows and object-storage objects for one reset. */
  record ResetSummary(int deletedRows, int deletedObjects) {}

  ResetSummary resetWorkspace(UUID workspaceId);
}
