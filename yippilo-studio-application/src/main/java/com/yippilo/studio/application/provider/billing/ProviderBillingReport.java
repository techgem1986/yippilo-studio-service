package com.yippilo.studio.application.provider.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Billing and usage figures as reported by a provider (never this app's estimates). Fields a provider
 * does not expose stay {@code null} or empty.
 */
public record ProviderBillingReport(
    Status status,
    String message,
    String currency,
    BigDecimal totalCost,
    List<Metric> metrics,
    List<DailyUsage> daily) {

  public enum Status {
    AVAILABLE,
    NOT_CONFIGURED,
    PERMISSION_REQUIRED,
    UNAVAILABLE
  }

  /** Money is kept as {@code amount} and {@code currency} so the client can convert it. */
  public record Metric(String label, String value, BigDecimal amount, String currency) {

    public Metric(String label, String value) {
      this(label, value, null, null);
    }

    public static Metric money(String label, BigDecimal amount, String currency) {
      return new Metric(label, null, amount, currency == null ? "USD" : currency);
    }
  }

  public record DailyUsage(LocalDate date, BigDecimal cost, BigDecimal quantity, String unit) {}

  public ProviderBillingReport {
    metrics = metrics == null ? List.of() : List.copyOf(metrics);
    daily = daily == null ? List.of() : List.copyOf(daily);
  }

  public static ProviderBillingReport available(
      String currency,
      BigDecimal totalCost,
      List<Metric> metrics,
      List<DailyUsage> daily,
      String message) {
    return new ProviderBillingReport(
        Status.AVAILABLE, message, currency, totalCost, metrics, daily);
  }

  public static ProviderBillingReport withStatus(Status status, String message) {
    return new ProviderBillingReport(status, message, null, null, List.of(), List.of());
  }
}
