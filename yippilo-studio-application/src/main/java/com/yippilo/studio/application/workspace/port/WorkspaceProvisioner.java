package com.yippilo.studio.application.workspace.port;

import java.util.UUID;

/**
 * Hook invoked inside the workspace-creation transaction so a feature can provision the rows a new
 * workspace owns (for example its provider registry, FR-WS-004). Implementations must be
 * idempotent: provisioning may be retried for workspaces created before the feature existed.
 */
@FunctionalInterface
public interface WorkspaceProvisioner {

  void provision(UUID workspaceId);
}
