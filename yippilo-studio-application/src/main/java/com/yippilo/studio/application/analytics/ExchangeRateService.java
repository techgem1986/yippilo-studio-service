package com.yippilo.studio.application.analytics;

import com.yippilo.studio.application.analytics.port.ExchangeRateSource;
import com.yippilo.studio.application.analytics.port.ExchangeRateSource.Rate;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

/**
 * The USD to INR rate used to display costs, which are recorded in USD. The rate is cached, and the
 * last known one is kept while the source is unavailable.
 */
public final class ExchangeRateService {

  static final Duration CACHE_TTL = Duration.ofHours(12);

  /** {@code rate} and {@code asOf} are null when no rate has been obtained yet. */
  public record ExchangeRate(String base, String quote, BigDecimal rate, LocalDate asOf) {}

  private final ExchangeRateSource source;
  private final Clock clock;
  private Rate cached;
  private Instant fetchedAt;

  public ExchangeRateService(ExchangeRateSource source, Clock clock) {
    this.source = source;
    this.clock = clock;
  }

  public synchronized ExchangeRate usdToInr() {
    Instant now = clock.instant();
    if (cached == null || fetchedAt.plus(CACHE_TTL).isBefore(now)) {
      try {
        cached = source.latest("USD", "INR");
        fetchedAt = now;
      } catch (RuntimeException exception) {
        // Keep serving the previous rate, if any; the next request tries again.
      }
    }
    return new ExchangeRate(
        "USD",
        "INR",
        cached == null ? null : cached.value(),
        cached == null ? null : cached.date());
  }
}
