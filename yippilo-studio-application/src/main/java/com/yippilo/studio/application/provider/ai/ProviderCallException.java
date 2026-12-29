package com.yippilo.studio.application.provider.ai;

import java.time.Duration;

/**
 * Failure raised by a provider adapter. Messages must never contain API keys, tokens or raw
 * provider response bodies that may echo credentials.
 */
public class ProviderCallException extends RuntimeException {

  private final ProviderFailureType failureType;
  private final boolean retryable;
  private final Duration retryAfter;

  public ProviderCallException(ProviderFailureType failureType, String message) {
    this(failureType, failureType.retryable(), message, null, null);
  }

  public ProviderCallException(ProviderFailureType failureType, String message, Throwable cause) {
    this(failureType, failureType.retryable(), message, cause, null);
  }

  public ProviderCallException(ProviderFailureType failureType, boolean retryable, String message) {
    this(failureType, retryable, message, null, null);
  }

  public ProviderCallException(
      ProviderFailureType failureType, boolean retryable, String message, Throwable cause) {
    this(failureType, retryable, message, cause, null);
  }

  /**
   * @param retryAfter delay the provider asked the client to wait (its {@code Retry-After} header
   *     or a documented capacity back-off), or {@code null} when the caller should use its own
   *     backoff
   */
  public ProviderCallException(
      ProviderFailureType failureType, boolean retryable, String message, Duration retryAfter) {
    this(failureType, retryable, message, null, retryAfter);
  }

  public ProviderCallException(
      ProviderFailureType failureType,
      boolean retryable,
      String message,
      Throwable cause,
      Duration retryAfter) {
    super(message, cause);
    this.failureType = failureType;
    this.retryable = retryable;
    this.retryAfter = retryAfter;
  }

  public ProviderFailureType failureType() {
    return failureType;
  }

  public boolean retryable() {
    return retryable;
  }

  /** Provider-requested delay before the next attempt, or {@code null} when none was supplied. */
  public Duration retryAfter() {
    return retryAfter;
  }
}
