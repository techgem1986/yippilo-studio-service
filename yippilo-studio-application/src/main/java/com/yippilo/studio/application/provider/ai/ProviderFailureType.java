package com.yippilo.studio.application.provider.ai;

/** Transport-neutral classification of provider call failures (FR-AI-004, FR-AI-014). */
public enum ProviderFailureType {
  AUTHENTICATION(true, false),
  RATE_LIMITED(false, true),
  TIMEOUT(false, true),
  UNAVAILABLE(false, true),
  INVALID_REQUEST(true, false),
  CONFIGURATION(true, false),
  CAPABILITY_NOT_SUPPORTED(true, false),
  UNKNOWN(true, true);

  private final boolean requiresUserAction;
  private final boolean retryable;

  ProviderFailureType(boolean requiresUserAction, boolean retryable) {
    this.requiresUserAction = requiresUserAction;
    this.retryable = retryable;
  }

  /** True when retrying the same call cannot help (bad key, bad request, misconfiguration). */
  public boolean requiresUserAction() {
    return requiresUserAction;
  }

  public boolean retryable() {
    return retryable;
  }
}
