package com.yippilo.studio.boot.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Provider hub execution limits and SSRF policy (FR-AI-009, FR-AI-012, FR-AI-015, SRS §10.2). */
@ConfigurationProperties(prefix = "yippilo.providers")
public class ProviderProperties {

  /**
   * Allows loopback provider endpoints (e.g. a local Ollama or a WireMock stub). Enabled only by
   * the development-only {@code local-models} profile and the test profile; disabled by default.
   */
  private boolean allowLoopbackEndpoints = false;

  /** Seeds the built-in provider catalog from registered adapters at startup (idempotent). */
  private boolean seedCatalog = true;

  /** Per-operation input token ceiling; larger requests are rejected before any paid call. */
  private long maxInputTokens = 8000;

  /**
   * Per-operation output token ceiling. It must stay above the largest built-in prompt budget
   * ({@code BuiltinPrompts.script()} and {@code rewrite()} ask for 2400) so script generation —
   * which video creation depends on — is never rejected by the admission gate.
   */
  private long maxOutputTokens = 4000;

  /** Bounded retry backoff between provider attempts (0 disables sleeping). */
  private Duration retryBackoff = Duration.ofMillis(200);

  public boolean isAllowLoopbackEndpoints() {
    return allowLoopbackEndpoints;
  }

  public void setAllowLoopbackEndpoints(boolean allowLoopbackEndpoints) {
    this.allowLoopbackEndpoints = allowLoopbackEndpoints;
  }

  public boolean isSeedCatalog() {
    return seedCatalog;
  }

  public void setSeedCatalog(boolean seedCatalog) {
    this.seedCatalog = seedCatalog;
  }

  public long getMaxInputTokens() {
    return maxInputTokens;
  }

  public void setMaxInputTokens(long maxInputTokens) {
    this.maxInputTokens = maxInputTokens;
  }

  public long getMaxOutputTokens() {
    return maxOutputTokens;
  }

  public void setMaxOutputTokens(long maxOutputTokens) {
    this.maxOutputTokens = maxOutputTokens;
  }

  public Duration getRetryBackoff() {
    return retryBackoff;
  }

  public void setRetryBackoff(Duration retryBackoff) {
    this.retryBackoff = retryBackoff;
  }
}
