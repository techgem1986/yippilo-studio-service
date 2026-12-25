package com.yippilo.studio.application.provider.ai;

import java.net.URI;
import java.util.Objects;

/**
 * Per-call provider context assembled from the provider registry and the decrypted credential. It
 * is only ever held in memory for the duration of one outbound call.
 */
public record CredentialContext(URI baseUrl, String apiKey, int timeoutSeconds) {

  public CredentialContext {
    Objects.requireNonNull(baseUrl, "baseUrl");
    if (apiKey == null || apiKey.isBlank()) {
      throw new IllegalArgumentException("apiKey must not be blank");
    }
    if (timeoutSeconds < 1) {
      throw new IllegalArgumentException("timeoutSeconds must be >= 1");
    }
  }

  @Override
  public String toString() {
    return "CredentialContext[baseUrl="
        + baseUrl
        + ", apiKey=***, timeoutSeconds="
        + timeoutSeconds
        + "]";
  }
}
