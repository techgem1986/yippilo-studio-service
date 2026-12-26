package com.yippilo.studio.application.shared;

/** Transport-neutral classification of an application error; the API layer maps it to HTTP. */
public enum ErrorCategory {
  VALIDATION,
  UNAUTHORIZED,
  FORBIDDEN,
  NOT_FOUND,
  CONFLICT,
  RATE_LIMITED,
  BUDGET_EXHAUSTED,
  PROVIDER_UNAVAILABLE,
  SERVICE_UNAVAILABLE,
  PAYLOAD_TOO_LARGE,
  INTERNAL
}
