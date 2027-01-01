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
  /**
   * The provider's prompt/content safety filter rejected the request itself (for example Cloudflare
   * Workers AI error 8007, "Input prompt contains NSFW content"). Retrying the same wording cannot
   * help, but a reworded prompt can — so it is kept apart from a plain invalid request.
   */
  CONTENT_FILTERED(false),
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
