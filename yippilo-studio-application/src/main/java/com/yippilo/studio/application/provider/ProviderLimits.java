package com.yippilo.studio.application.provider;

import java.time.Duration;

/**
 * Provider execution limits enforced before every paid call (FR-AI-009, FR-AI-012, FR-BILL-008):
 * per-operation token ceilings and the bounded retry backoff.
 */
public record ProviderLimits(long maxInputTokens, long maxOutputTokens, Duration retryBackoff) {

  public ProviderLimits {
    if (maxInputTokens < 1) {
      throw new IllegalArgumentException("maxInputTokens must be >= 1");
    }
    if (maxOutputTokens < 1) {
      throw new IllegalArgumentException("maxOutputTokens must be >= 1");
    }
    if (retryBackoff == null || retryBackoff.isNegative()) {
      throw new IllegalArgumentException("retryBackoff must be >= 0");
    }
  }

  /**
   * Clamps an internally chosen output token budget (a built-in prompt budget) to the configured
   * per-operation ceiling. The admission gate still rejects explicitly requested budgets above the
   * ceiling; built-in prompts degrade to the ceiling instead of failing the whole operation.
   */
  public int clampOutputTokens(int requested) {
    long bounded = Math.min(Math.max(requested, 1), maxOutputTokens);
    return (int) Math.min(bounded, Integer.MAX_VALUE);
  }
}
