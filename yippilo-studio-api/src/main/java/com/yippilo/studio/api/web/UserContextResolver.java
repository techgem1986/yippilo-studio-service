package com.yippilo.studio.api.web;

import com.yippilo.studio.api.identity.CurrentUser;
import com.yippilo.studio.application.identity.AuthenticatedUser;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.identity.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Resolves the acting account for every request. All creator data is scoped to the authenticated
 * account itself; no client-supplied scope header or session scope is trusted. Platform-wide
 * (admin) endpoints additionally require {@code users.role = ADMIN}.
 */
@Component
public class UserContextResolver {

  /** Verified actor and account role for the current request. */
  public record UserContext(UUID userId, UserRole role) {

    public boolean isAdmin() {
      return role == UserRole.ADMIN;
    }

    public void requireAdmin() {
      if (!isAdmin()) {
        throw ApplicationException.forbidden(
            "ADMIN_ROLE_REQUIRED", "Administrator role is required.");
      }
    }
  }

  public UserContext resolve(Authentication authentication) {
    AuthenticatedUser principal = CurrentUser.require(authentication);
    return new UserContext(principal.userId(), principal.role());
  }

  /** Request scoping was removed with the workspace concept; kept as a delegating overload. */
  public UserContext resolve(Authentication authentication, HttpServletRequest request) {
    return resolve(authentication);
  }
}
