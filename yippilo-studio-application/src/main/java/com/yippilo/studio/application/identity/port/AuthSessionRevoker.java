package com.yippilo.studio.application.identity.port;

import java.util.UUID;

/** Revokes every authenticated session for a user (used after password reset). */
public interface AuthSessionRevoker {

  void revokeAllForUser(UUID userId);
}
