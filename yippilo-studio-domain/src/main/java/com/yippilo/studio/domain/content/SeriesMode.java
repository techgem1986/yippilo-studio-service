package com.yippilo.studio.domain.content;

import java.util.Locale;

/**
 * Series kind: {@link #SERIES} is a scheduled series shown on the Series page, {@link #ONE_TIME} is
 * a one-off "publish now" run that stays hidden from the series list (V020).
 */
public enum SeriesMode {
  SERIES,
  ONE_TIME;

  public static SeriesMode parse(String raw) {
    if (raw == null || raw.isBlank()) {
      return SERIES;
    }
    try {
      return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("mode must be SERIES or ONE_TIME");
    }
  }
}
