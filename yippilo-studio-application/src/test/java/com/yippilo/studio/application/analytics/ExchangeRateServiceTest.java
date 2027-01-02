package com.yippilo.studio.application.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.analytics.port.ExchangeRateSource;
import com.yippilo.studio.application.analytics.port.ExchangeRateSource.Rate;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ExchangeRateServiceTest {

  private final ExchangeRateSource source = mock(ExchangeRateSource.class);
  private final Clock clock = mock(Clock.class);
  private final ExchangeRateService service = new ExchangeRateService(source, clock);

  @Test
  void keepsTheLastKnownRateWhileTheSourceIsDown() {
    Instant start = Instant.parse("2026-03-07T00:00:00Z");
    when(clock.instant()).thenReturn(start, start.plus(ExchangeRateService.CACHE_TTL).plusSeconds(1));
    when(source.latest("USD", "INR"))
        .thenReturn(new Rate(BigDecimal.valueOf(91), LocalDate.parse("2026-03-06")))
        .thenThrow(new IllegalStateException("down"));

    service.usdToInr();

    assertThat(service.usdToInr().rate()).isEqualByComparingTo("91");
  }

  @Test
  void reportsNoRateWhenNoneWasEverFetched() {
    when(clock.instant()).thenReturn(Instant.parse("2026-03-07T00:00:00Z"));
    when(source.latest("USD", "INR")).thenThrow(new IllegalStateException("down"));

    assertThat(service.usdToInr().rate()).isNull();
  }
}
