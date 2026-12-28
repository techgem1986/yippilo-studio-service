package com.yippilo.studio.application.workspace;

import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.workspace.port.WorkspaceExportPort;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Workspace export and permanent deletion lifecycle (FR-WS-005, T071). Export is administrator-only
 * and secret-free; deletion requires the workspace-name confirmation, removes the workspace object
 * storage prefix before the database cascade and records an audit trail afterwards (the audit table
 * is intentionally not cascaded).
 */
public final class WorkspaceLifecycleService {

  private final WorkspaceService workspaceService;
  private final WorkspaceExportPort exportPort;
  private final ObjectStoragePort objectStorage;
  private final AuditPort auditPort;
  private final Clock clock;

  public WorkspaceLifecycleService(
      WorkspaceService workspaceService,
      WorkspaceExportPort exportPort,
      ObjectStoragePort objectStorage,
      AuditPort auditPort,
      Clock clock) {
    this.workspaceService = workspaceService;
    this.exportPort = exportPort;
    this.objectStorage = objectStorage;
    this.auditPort = auditPort;
    this.clock = clock;
  }

  /** Portable workspace export (ADMIN only); records an audit entry without secret material. */
  public Map<String, Object> export(UUID actorUserId, UUID workspaceId) {
    WorkspaceView view = requireAdmin(workspaceId, actorUserId);
    Map<String, Object> document = new LinkedHashMap<>(exportPort.exportDocument(workspaceId));
    document.put("exportedAt", clock.instant().toString());
    auditPort.record(
        new AuditEntry(
            workspaceId,
            actorUserId,
            "WORKSPACE_EXPORTED",
            "workspace",
            workspaceId.toString(),
            Map.of("workspaceName", view.workspace().name())));
    return document;
  }

  /**
   * Deletes a workspace: removes its object-storage prefix, then the database rows (cascade with
   * the confirmed name) and records the deletion with the number of removed storage objects.
   */
  public int delete(UUID actorUserId, UUID workspaceId, String confirmName) {
    WorkspaceView view = requireAdmin(workspaceId, actorUserId);
    int deletedObjects = objectStorage.deletePrefix("workspaces/" + workspaceId + "/");
    workspaceService.delete(workspaceId, actorUserId, confirmName);
    auditPort.record(
        new AuditEntry(
            workspaceId,
            actorUserId,
            "WORKSPACE_STORAGE_CLEANED",
            "workspace",
            workspaceId.toString(),
            Map.of("workspaceName", view.workspace().name(), "deletedObjects", deletedObjects)));
    return deletedObjects;
  }

  private WorkspaceView requireAdmin(UUID workspaceId, UUID actorUserId) {
    WorkspaceView view = workspaceService.get(workspaceId, actorUserId);
    if (view.role() != UserRole.ADMIN) {
      throw ApplicationException.forbidden(
          "ADMIN_ROLE_REQUIRED", "Workspace administrator role is required.");
    }
    return view;
  }
}
