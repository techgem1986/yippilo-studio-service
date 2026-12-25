package com.yippilo.studio.api.security;

import com.yippilo.studio.api.error.ProblemResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/** Emits RFC 9457 problem responses for unauthenticated and forbidden requests. */
public final class ProblemSecurityHandlers {

  private ProblemSecurityHandlers() {}

  public static AuthenticationEntryPoint authenticationEntryPoint() {
    return (request, response, exception) -> writeUnauthorized(request, response, exception);
  }

  public static AccessDeniedHandler accessDeniedHandler() {
    return (request, response, exception) -> writeForbidden(request, response, exception);
  }

  private static void writeUnauthorized(
      HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
      throws IOException {
    ProblemResponseWriter.write(
        request,
        response,
        HttpServletResponse.SC_UNAUTHORIZED,
        "UNAUTHENTICATED",
        "Authentication required",
        "Sign in to access this resource.");
  }

  private static void writeForbidden(
      HttpServletRequest request, HttpServletResponse response, AccessDeniedException exception)
      throws IOException {
    ProblemResponseWriter.write(
        request,
        response,
        HttpServletResponse.SC_FORBIDDEN,
        "ACCESS_DENIED",
        "Access denied",
        "You do not have permission to perform this action.");
  }
}
