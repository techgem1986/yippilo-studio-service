package com.yippilo.studio.application.shared;

import java.util.UUID;

/**
 * Ownership boundary for per-user data. Every record belongs to exactly one account; a request
 * acting for a different account is refused so cross-account access never succeeds. Internal
 * workflows (background jobs) call services without an actor and are trusted to act for the owning
 * account.
 */
public final class OwnerGuard {

  private OwnerGuard() {}

  public static void requireOwner(UUID ownerUserId, UUID actorUserId) {
    if (ownerUserId == null) {
      throw ApplicationException.forbidden("ACCESS_DENIED", "You do not have access to this data.");
    }
    if (actorUserId == null) {
      return;
    }
    if (!ownerUserId.equals(actorUserId)) {
      throw ApplicationException.forbidden("ACCESS_DENIED", "You do not have access to this data.");
    }
  }
}
