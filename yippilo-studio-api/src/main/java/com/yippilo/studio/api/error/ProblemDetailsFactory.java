package com.yippilo.studio.api.error;

import com.yippilo.studio.application.shared.ErrorCategory;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** Builds RFC 9457 problem details with a stable type, code, instance and request id. */
public final class ProblemDetailsFactory {

  public static final String PROBLEM_TYPE_PREFIX = "https://yippilo.local/problems/";

  private ProblemDetailsFactory() {}

  public static ProblemDetail create(
      int status, String code, String title, String detail, HttpServletRequest request) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
    problem.setType(URI.create(PROBLEM_TYPE_PREFIX + code.toLowerCase(Locale.ROOT)));
    problem.setTitle(title);
    problem.setInstance(URI.create(request.getRequestURI()));
    problem.setProperty("code", code);
    problem.setProperty("requestId", ProblemResponseWriter.requestId(request));
    return problem;
  }

  static int statusFor(ErrorCategory category) {
    return switch (category) {
      case VALIDATION -> HttpStatus.BAD_REQUEST.value();
      case UNAUTHORIZED -> HttpStatus.UNAUTHORIZED.value();
      case FORBIDDEN -> HttpStatus.FORBIDDEN.value();
      case NOT_FOUND -> HttpStatus.NOT_FOUND.value();
      case CONFLICT -> HttpStatus.CONFLICT.value();
      case RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS.value();
      case BUDGET_EXHAUSTED -> HttpStatus.PAYMENT_REQUIRED.value();
      case PROVIDER_UNAVAILABLE -> HttpStatus.BAD_GATEWAY.value();
      case SERVICE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE.value();
      case PAYLOAD_TOO_LARGE -> HttpStatus.CONTENT_TOO_LARGE.value();
      case INTERNAL -> HttpStatus.INTERNAL_SERVER_ERROR.value();
    };
  }

  static String titleFor(ErrorCategory category) {
    return switch (category) {
      case VALIDATION -> "Validation failed";
      case UNAUTHORIZED -> "Authentication required";
      case FORBIDDEN -> "Access denied";
      case NOT_FOUND -> "Resource not found";
      case CONFLICT -> "Conflict";
      case RATE_LIMITED -> "Rate limit exceeded";
      case BUDGET_EXHAUSTED -> "Budget exhausted";
      case PROVIDER_UNAVAILABLE -> "Upstream provider unavailable";
      case SERVICE_UNAVAILABLE -> "Service unavailable";
      case PAYLOAD_TOO_LARGE -> "Payload too large";
      case INTERNAL -> "Internal server error";
    };
  }
}
