package com.yippilo.studio.application.shared;

import java.util.Objects;

/**
 * Explicit, code-carrying error raised by use cases. The API layer maps {@link #category()} to an
 * HTTP status and RFC 9457 problem detail, keeping this module free of transport types.
 */
public class ApplicationException extends RuntimeException {

  private final String code;
  private final ErrorCategory category;

  public ApplicationException(String code, ErrorCategory category, String message) {
    this(code, category, message, null);
  }

  public ApplicationException(
      String code, ErrorCategory category, String message, Throwable cause) {
    super(Objects.requireNonNull(message, "message"), cause);
    this.code = Objects.requireNonNull(code, "code");
    this.category = Objects.requireNonNull(category, "category");
  }

  public String code() {
    return code;
  }

  public ErrorCategory category() {
    return category;
  }

  public static ApplicationException validation(String code, String message) {
    return new ApplicationException(code, ErrorCategory.VALIDATION, message);
  }

  public static ApplicationException unauthorized(String code, String message) {
    return new ApplicationException(code, ErrorCategory.UNAUTHORIZED, message);
  }

  public static ApplicationException forbidden(String code, String message) {
    return new ApplicationException(code, ErrorCategory.FORBIDDEN, message);
  }

  public static ApplicationException notFound(String code, String message) {
    return new ApplicationException(code, ErrorCategory.NOT_FOUND, message);
  }

  public static ApplicationException conflict(String code, String message) {
    return new ApplicationException(code, ErrorCategory.CONFLICT, message);
  }

  public static ApplicationException rateLimited(String code, String message) {
    return new ApplicationException(code, ErrorCategory.RATE_LIMITED, message);
  }

  public static ApplicationException budgetExhausted(String code, String message) {
    return new ApplicationException(code, ErrorCategory.BUDGET_EXHAUSTED, message);
  }

  public static ApplicationException providerUnavailable(String code, String message) {
    return new ApplicationException(code, ErrorCategory.PROVIDER_UNAVAILABLE, message);
  }

  public static ApplicationException serviceUnavailable(String code, String message) {
    return new ApplicationException(code, ErrorCategory.SERVICE_UNAVAILABLE, message);
  }

  public static ApplicationException payloadTooLarge(String code, String message) {
    return new ApplicationException(code, ErrorCategory.PAYLOAD_TOO_LARGE, message);
  }
}
