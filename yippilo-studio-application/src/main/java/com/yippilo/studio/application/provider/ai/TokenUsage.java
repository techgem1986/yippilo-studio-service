package com.yippilo.studio.application.provider.ai;

import com.yippilo.studio.domain.provider.UsageSource;

/** Token counts reported by the provider or estimated locally, with their provenance label. */
public record TokenUsage(Integer inputTokens, Integer outputTokens, UsageSource source) {

  public static TokenUsage estimated(int inputTokens, int outputTokens) {
    return new TokenUsage(inputTokens, outputTokens, UsageSource.ESTIMATED);
  }

  public static TokenUsage reported(int inputTokens, int outputTokens) {
    return new TokenUsage(inputTokens, outputTokens, UsageSource.PROVIDER_REPORTED);
  }

  public static TokenUsage none() {
    return new TokenUsage(null, null, UsageSource.ESTIMATED);
  }
}
