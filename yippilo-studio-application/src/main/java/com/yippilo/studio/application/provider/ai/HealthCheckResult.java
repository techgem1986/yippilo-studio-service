package com.yippilo.studio.application.provider.ai;

import com.yippilo.studio.domain.provider.HealthStatus;
import java.math.BigDecimal;

/** Result of a provider health probe (FR-AI-014) plus optional balance capture (FR-AI-011). */
public record HealthCheckResult(
    HealthStatus status, Integer latencyMs, String detail, ProviderBalance balance) {

  public static HealthCheckResult of(HealthStatus status, Integer latencyMs, String detail) {
    return new HealthCheckResult(status, latencyMs, detail, null);
  }

  public record ProviderBalance(BigDecimal balance, String unit, String currency, String detail) {}
}
