package com.yippilo.studio.application.shared;

/**
 * Masks secrets before they leave the application boundary (API responses, logs, audit entries).
 * Secrets are never returned in full.
 */
public final class SecretMasker {

  private static final String MASK = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022";

  private SecretMasker() {}

  public static String mask(String secret) {
    if (secret == null || secret.isBlank()) {
      return MASK;
    }
    String trimmed = secret.strip();
    if (trimmed.length() <= 8) {
      return MASK;
    }
    return trimmed.substring(0, 4) + MASK + trimmed.substring(trimmed.length() - 4);
  }
}
