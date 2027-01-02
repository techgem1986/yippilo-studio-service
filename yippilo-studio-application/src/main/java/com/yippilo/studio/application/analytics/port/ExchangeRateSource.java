package com.yippilo.studio.application.analytics.port;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Public source of daily foreign exchange rates. */
public interface ExchangeRateSource {

  /** How much one unit of {@code base} is worth in {@code quote}, and the day the rate is from. */
  record Rate(BigDecimal value, LocalDate date) {}

  Rate latest(String base, String quote);
}
