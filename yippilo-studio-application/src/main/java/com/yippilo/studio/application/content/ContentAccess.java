package com.yippilo.studio.application.content;

import com.yippilo.studio.application.shared.OwnerGuard;
import java.util.UUID;

/** Shared user authorisation checks for content use cases. */
final class ContentAccess {

  private ContentAccess() {}

  static void requireOwner(UUID ownerUserId, UUID actorUserId) {
    OwnerGuard.requireOwner(ownerUserId, actorUserId);
  }
}
