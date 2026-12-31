package com.yippilo.studio.application.analytics;

import com.yippilo.studio.application.shared.ApplicationException;
import java.time.Duration;
import java.util.Locale;

/** Time-range presets and bucket granularity for the admin Usage Dashboard filter. */
public final class UsageRange {

  private UsageRange() {}

  /** Selectable time-range presets (resolved against the clock when no explicit range is given). */
  public enum Preset {
    LAST_24_HOURS,
    LAST_7_DAYS,
    LAST_30_DAYS,
    LAST_2_MONTHS;

    public static Preset parse(String raw) {
      if (raw == null || raw.isBlank()) {
        return LAST_7_DAYS;
      }
      try {
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation(
            "INVALID_USAGE_RANGE",
            "range must be LAST_24_HOURS, LAST_7_DAYS, LAST_30_DAYS or LAST_2_MONTHS.");
      }
    }

    public Duration window() {
      return switch (this) {
        case LAST_24_HOURS -> Duration.ofHours(24);
        case LAST_7_DAYS -> Duration.ofDays(7);
        case LAST_30_DAYS -> Duration.ofDays(30);
        case LAST_2_MONTHS -> Duration.ofDays(60);
      };
    }

    public Bucket defaultBucket() {
      return this == LAST_24_HOURS ? Bucket.HOUR : Bucket.DAY;
    }
  }

  /** Time-bucket granularity of the dashboard time series. */
  public enum Bucket {
    HOUR,
    DAY,
    WEEK;

    public static Bucket parse(String raw) {
      if (raw == null || raw.isBlank()) {
        return DAY;
      }
      try {
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation(
            "INVALID_BUCKET", "bucket must be HOUR, DAY or WEEK.");
      }
    }
  }
}
