package com.yippilo.studio.api.security;

import com.yippilo.studio.application.identity.AuthenticatedUser;
import com.yippilo.studio.application.identity.port.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Reject pre-existing local sessions and disabled accounts when Firebase mode is enabled. */
final class FirebaseSessionFilter extends OncePerRequestFilter {
  private final FirebaseProperties properties;
  private final UserRepository users;

  FirebaseSessionFilter(FirebaseProperties properties, UserRepository users) {
    this.properties = properties;
    this.users = users;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    if (properties.enabled()
        && authentication != null
        && authentication.getPrincipal() instanceof AuthenticatedUser principal
        && (!users.hasFirebaseIdentity(principal.userId())
            || users.findById(principal.userId()).filter(user -> user.isActive()).isEmpty())) {
      var session = request.getSession(false);
      if (session != null) {
        session.invalidate();
      }
      SecurityContextHolder.clearContext();
    }
    chain.doFilter(request, response);
  }
}
