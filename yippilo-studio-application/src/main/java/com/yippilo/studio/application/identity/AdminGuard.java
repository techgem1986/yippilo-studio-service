package com.yippilo.studio.application.identity;

import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserRole;
import java.util.UUID;

/**
 * Platform administrator authorization for global configuration and reporting use cases (persona
 * 2). The role comes from the account itself ({@code users.role}), not from any scoped membership.
 */
public final class AdminGuard {

  private final UserRepository userRepository;

  public AdminGuard(UserRepository userRepository) {
    this.userRepository = userRepository;
  }

  public boolean isAdmin(UUID actorUserId) {
    if (actorUserId == null) {
      return false;
    }
    return userRepository
        .findById(actorUserId)
        .map(account -> account.role() == UserRole.ADMIN)
        .orElse(false);
  }

  public void requireAdmin(UUID actorUserId) {
    if (!isAdmin(actorUserId)) {
      throw ApplicationException.forbidden(
          "ADMIN_ROLE_REQUIRED", "Administrator role is required.");
    }
  }

  /** Convenience overload used by services that already loaded the acting account. */
  public void requireAdmin(UserAccount account) {
    if (account == null || account.role() != UserRole.ADMIN) {
      throw ApplicationException.forbidden(
          "ADMIN_ROLE_REQUIRED", "Administrator role is required.");
    }
  }
}
