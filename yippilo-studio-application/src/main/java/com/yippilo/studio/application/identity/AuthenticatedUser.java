package com.yippilo.studio.application.identity;

import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserRole;
import java.io.Serializable;
import java.security.Principal;
import java.util.UUID;

/**
 * Session principal carried by Spring Security; never includes credentials. Serializable because it
 * is persisted inside the database-backed HTTP session (Spring Session JDBC).
 */
public record AuthenticatedUser(UUID userId, String email, String displayName, UserRole role)
    implements Principal, Serializable {

  private static final long serialVersionUID = 1L;

  public static AuthenticatedUser from(UserAccount account) {
    return new AuthenticatedUser(
        account.id(), account.email(), account.displayName(), account.role());
  }

  @Override
  public String getName() {
    return userId.toString();
  }
}
