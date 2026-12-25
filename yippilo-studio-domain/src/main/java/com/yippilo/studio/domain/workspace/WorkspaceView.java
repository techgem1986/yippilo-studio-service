package com.yippilo.studio.domain.workspace;

import com.yippilo.studio.domain.identity.UserRole;

/** Workspace listing entry with the caller's role. */
public record WorkspaceView(Workspace workspace, UserRole role) {}
