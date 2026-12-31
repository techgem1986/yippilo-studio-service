package com.yippilo.studio.application.provider.ai;

/**
 * Transport-neutral classification of provider call failures (FR-AI-004, FR-AI-014). {@code
 * retryable} tells the routing layer whether trying another provider/model can help.
 */
public enum ProviderFailureType {
  AUTHENTICATION(false),
  RATE_LIMITED(true),
  TIMEOUT(true),
  UNAVAILABLE(true),
  INVALID_REQUEST(false),
  CONFIGURATION(false),
  CAPABILITY_NOT_SUPPORTED(false),
  UNKNOWN(true);

  private final boolean retryable;

  ProviderFailureType(boolean retryable) {
    this.retryable = retryable;
  }

  public boolean retryable() {
    return retryable;
  }
}
