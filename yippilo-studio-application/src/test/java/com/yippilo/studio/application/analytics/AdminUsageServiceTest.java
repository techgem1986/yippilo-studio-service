package com.yippilo.studio.application.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.analytics.port.AdminUsageRepository;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository.UsageSlice;
import com.yippilo.studio.application.identity.AdminGuard;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdminUsageServiceTest {

  @Test
  void keepsActualAndEstimatedApartAndNeverPricesTheUnknownAsZero() {
    AdminUsageRepository repository = mock(AdminUsageRepository.class);
    when(repository.countVideosCreated(any(), any())).thenReturn(2L);
    when(repository.usageSlices(any(), any()))
        .thenReturn(
            List.of(
                // 2 calls, one of them retried once
                slice("SCRIPT_GENERATION", "token", true, true, true, false, 2, 3, "900", "0.4", "0"),
                slice("SCRIPT_GENERATION", "token", false, true, true, false, 1, 1, "100", "0.1", "0"),
                slice("IMAGE_GENERATION", "image", true, true, false, false, 4, 4, "4", "0", "0"),
                slice("VOICE_GENERATION", null, false, false, true, true, 1, 1, "0", "9", "0.25")));
    AdminUsageService service =
        new AdminUsageService(
            repository, mock(AdminGuard.class), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

    var overview = service.overview(UUID.randomUUID(), null, null, null, null);

    var totals = overview.totals();
    assertThat(totals.calls()).isEqualTo(9);
    assertThat(totals.failedCalls()).isEqualTo(2);
    assertThat(totals.unpricedCalls()).isEqualTo(4);
    assertThat(totals.actualUsage())
        .isEqualTo(Map.of("token", new BigDecimal("900"), "image", new BigDecimal("4")));
    assertThat(totals.estimatedUsage()).isEqualTo(Map.of("token", new BigDecimal("100")));
    assertThat(totals.estimatedCost()).isEqualByComparingTo("0.5");
    assertThat(totals.actualCost()).isEqualByComparingTo("0.25");
    assertThat(overview.avgEstimatedCostPerVideo()).isEqualByComparingTo("0.25");
    assertThat(overview.byTask())
        .filteredOn(row -> row.key().equals("IMAGE_GENERATION"))
        .singleElement()
        .satisfies(row -> assertThat(row.usage().estimatedCost()).isNull());
  }

  private static UsageSlice slice(
      String task,
      String unit,
      boolean measured,
      boolean succeeded,
      boolean costKnown,
      boolean costReported,
      long rows,
      long attempts,
      String quantity,
      String estimated,
      String actual) {
    return new UsageSlice(
        "provider", "Provider", task, "model", "Model", unit, measured, succeeded, costKnown,
        costReported, rows, attempts, new BigDecimal(quantity), new BigDecimal(estimated),
        new BigDecimal(actual));
  }
}
