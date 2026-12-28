package com.yippilo.studio.domain.social;

import java.util.Locale;
import java.util.Optional;

/**
 * How the publishing provider reaches the rendered media file (SRS §3.2): a direct public HTTPS
 * bucket, temporary signed hosting, or an optional hosted publishing relay. Every mode exposes an
 * expiring media URL validated for reachability before a provider upload starts.
 */
public enum MediaDeliveryMode {
  DIRECT_PUBLIC_HTTPS,
  TEMPORARY_SIGNED_HOSTING,
  HOSTED_RELAY;

  public static Optional<MediaDeliveryMode> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(MediaDeliveryMode.valueOf(value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
