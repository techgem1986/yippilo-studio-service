package com.yippilo.studio.domain.provider;

import java.util.Objects;
import java.util.UUID;

/**
 * Task-to-model routing row (FR-AI-007..009). A null {@code modelId} explicitly clears routing. A
 * fallback is only allowed together with a primary model — the system never falls back silently.
 */
public record TaskMapping(
    TaskType task,
    UUID providerId,
    UUID modelId,
    UUID fallbackModelId,
    int timeoutSeconds,
    int maxRetries) {

  public static final int DEFAULT_TIMEOUT_SECONDS = 60;
  public static final int DEFAULT_MAX_RETRIES = 1;

  public TaskMapping {
    Objects.requireNonNull(task, "task");
    if (timeoutSeconds < 1 || timeoutSeconds > 600) {
      throw new IllegalArgumentException("timeoutSeconds must be 1..600");
    }
    if (maxRetries < 0 || maxRetries > 5) {
      throw new IllegalArgumentException("maxRetries must be 0..5");
    }
    if (modelId == null && fallbackModelId != null) {
      throw new IllegalArgumentException("fallbackModelId requires a primary modelId");
    }
    if (modelId != null && modelId.equals(fallbackModelId)) {
      throw new IllegalArgumentException("fallbackModelId must differ from modelId");
    }
  }

  public static TaskMapping unconfigured(TaskType task) {
    return new TaskMapping(task, null, null, null, DEFAULT_TIMEOUT_SECONDS, DEFAULT_MAX_RETRIES);
  }

  public boolean hasPrimary() {
    return modelId != null;
  }

  public boolean hasFallback() {
    return fallbackModelId != null;
  }
}
