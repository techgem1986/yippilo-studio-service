package com.yippilo.studio.adapters.provider;

import com.yippilo.studio.adapters.provider.GoogleCloudBillingClient.ExportRow;
import com.yippilo.studio.application.provider.billing.ProviderBillingAdapter;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.DailyUsage;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.Metric;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Reads one Google service's cost from the Cloud Billing BigQuery export. */
abstract class GoogleCloudBillingAdapter implements ProviderBillingAdapter {

  private static final int MAX_SKUS = 10;

  private final GoogleCloudBillingClient client;

  GoogleCloudBillingAdapter(GoogleCloudBillingClient client) {
    this.client = client;
  }

  /** Names of the service in the billing export ({@code service.description}). */
  abstract List<String> services();

  @Override
  public String consoleUrl() {
    return "https://console.cloud.google.com/billing";
  }

  @Override
  public boolean usesApiKey() {
    return false;
  }

  @Override
  public ProviderBillingReport fetch(Request request) {
    List<ExportRow> rows =
        client.dailyCosts(request.cloudBilling(), services(), request.from(), request.to());
    String currency = rows.isEmpty() ? "USD" : rows.getFirst().currency();
    BigDecimal gross = BigDecimal.ZERO;
    BigDecimal credits = BigDecimal.ZERO;
    Map<LocalDate, BigDecimal> dailyNet = new TreeMap<>();
    Map<String, SkuTotal> skus = new LinkedHashMap<>();
    for (ExportRow row : rows) {
      gross = gross.add(row.cost());
      credits = credits.add(row.credits());
      BigDecimal net = row.cost().add(row.credits());
      dailyNet.merge(row.day(), net, BigDecimal::add);
      if (row.sku() != null) {
        skus.merge(row.sku(), new SkuTotal(row.unit(), row.usage(), net), SkuTotal::add);
      }
    }
    List<DailyUsage> daily =
        dailyNet.entrySet().stream()
            .map(day -> new DailyUsage(day.getKey(), day.getValue(), null, null))
            .toList();
    List<Metric> metrics = new ArrayList<>();
    if (!rows.isEmpty()) {
      metrics.add(Metric.money("Gross cost", gross, currency));
      metrics.add(Metric.money("Credits applied", credits.negate(), currency));
      String billingCurrency = currency;
      skus.entrySet().stream()
          .sorted(
              Comparator.comparing(
                  (Map.Entry<String, SkuTotal> sku) -> sku.getValue().cost(),
                  Comparator.reverseOrder()))
          .limit(MAX_SKUS)
          .forEach(
              sku ->
                  metrics.add(
                      new Metric(
                          sku.getKey(),
                          sku.getValue().quantity(),
                          sku.getValue().cost(),
                          billingCurrency)));
    }
    return ProviderBillingReport.available(
        currency,
        gross.add(credits),
        metrics,
        daily,
        rows.isEmpty()
            ? "No charges in the billing export for this range. Export data can lag by a day or more."
            : "From the Cloud Billing export, which can lag by a day or more.");
  }

  private record SkuTotal(String unit, BigDecimal usage, BigDecimal cost) {
    SkuTotal add(SkuTotal other) {
      return new SkuTotal(unit, usage.add(other.usage), cost.add(other.cost));
    }

    String quantity() {
      String amount = usage.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
      return unit == null ? amount : amount + " " + unit;
    }
  }
}
