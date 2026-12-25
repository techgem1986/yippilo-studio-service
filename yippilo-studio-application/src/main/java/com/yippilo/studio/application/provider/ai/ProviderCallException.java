package com.yippilo.studio.application.provider.ai;

/**
 * Failure raised by a provider adapter. Messages must never contain API keys, tokens or raw
 * provider response bodies that may echo credentials.
 */
public class ProviderCallException extends RuntimeException {

  private final ProviderFailureType failureType;
  private final boolean retryable;

  public ProviderCallException(ProviderFailureType failureType, String message) {
    this(failureType, failureType.retryable(), message, null);
  }

  public ProviderCallException(ProviderFailureType failureType, String message, Throwable cause) {
    this(failureType, failureType.retryable(), message, cause);
  }

  public ProviderCallException(ProviderFailureType failureType, boolean retryable, String message) {
    this(failureType, retryable, message, null);
  }

  public ProviderCallException(
      ProviderFailureType failureType, boolean retryable, String message, Throwable cause) {
    super(message, cause);
    this.failureType = failureType;
    this.retryable = retryable;
  }

  public ProviderFailureType failureType() {
    return failureType;
  }

  public boolean retryable() {
    return retryable;
  }
}
