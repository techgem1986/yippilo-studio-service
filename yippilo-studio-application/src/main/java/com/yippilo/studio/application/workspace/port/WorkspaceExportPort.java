package com.yippilo.studio.application.workspace.port;

import java.util.Map;
import java.util.UUID;

/** Builds the portable, secret-free workspace export document (FR-WS-005, T071). */
public interface WorkspaceExportPort {

  /**
   * Returns the export sections for a workspace: metadata rows only (no credential material, OAuth
   * tokens or encrypted values) so the document can be shared safely.
   */
  Map<String, Object> exportDocument(UUID workspaceId);
}
