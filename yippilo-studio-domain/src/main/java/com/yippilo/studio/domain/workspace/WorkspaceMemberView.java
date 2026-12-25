package com.yippilo.studio.domain.workspace;

import com.yippilo.studio.domain.identity.UserRole;
import java.util.UUID;

/** Member list projection including identity display fields. */
public record WorkspaceMemberView(
    UUID userId, String email, String displayName, UserRole role, String status) {}
