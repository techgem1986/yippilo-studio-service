package com.yippilo.studio.application.identity.port;

/** Revokes every authenticated session for a user (used after password reset). */
public interface AuthSessionRevoker {

  void revokeAllForUser(String email);
}
