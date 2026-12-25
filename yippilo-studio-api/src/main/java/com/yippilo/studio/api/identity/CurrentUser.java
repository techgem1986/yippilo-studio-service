package com.yippilo.studio.api.identity;

import com.yippilo.studio.application.identity.AuthenticatedUser;
import com.yippilo.studio.application.shared.ApplicationException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;

/** Resolves the authenticated principal from the security context. */
public final class CurrentUser {

  private CurrentUser() {}

  public static AuthenticatedUser require(Authentication authentication) {
    if (authentication != null
        && !(authentication instanceof AnonymousAuthenticationToken)
        && authentication.getPrincipal() instanceof AuthenticatedUser user) {
      return user;
    }
    throw ApplicationException.unauthorized("UNAUTHENTICATED", "Sign in to access this resource.");
  }

  public static AuthenticatedUser orNull(Authentication authentication) {
    if (authentication != null
        && !(authentication instanceof AnonymousAuthenticationToken)
        && authentication.getPrincipal() instanceof AuthenticatedUser user) {
      return user;
    }
    return null;
  }
}
