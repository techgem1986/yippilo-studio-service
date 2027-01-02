package com.yippilo.studio.adapters.provider;

import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.resolve;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.timeout;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.billing.ProviderBillingAdapter;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.DailyUsage;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.Metric;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** ElevenLabs plan, quota, invoice and daily character usage. */
@Component
public class ElevenLabsBillingAdapter implements ProviderBillingAdapter {

  private static final String PERMISSION_HINT =
      "ElevenLabs refused the billing request. Give the API key the User: Read permission";

  private final ProviderHttpTransport transport;

  public ElevenLabsBillingAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "elevenlabs";
  }

  @Override
  public String consoleUrl() {
    return "https://elevenlabs.io/app/subscription";
  }

  @Override
  public ProviderBillingReport fetch(Request request) {
    CredentialContext context = request.apiCredential();
    JsonNode subscription = get(context, "/user/subscription");
    String currency = ProviderJson.text(subscription, "currency");
    currency = currency == null ? "USD" : currency.toUpperCase();

    List<Metric> metrics = new ArrayList<>();
    String tier = ProviderJson.text(subscription, "tier");
    if (tier != null) {
      metrics.add(new Metric("Plan", tier));
    }
    Long used = ProviderJson.longValue(subscription, "character_count");
    Long limit = ProviderJson.longValue(subscription, "character_limit");
    if (used != null && limit != null) {
      metrics.add(
          new Metric(
              "Characters used", BillingSupport.count(used) + " of " + BillingSupport.count(limit)));
    }
    Long reset = ProviderJson.longValue(subscription, "next_character_count_reset_unix");
    if (reset != null) {
      metrics.add(
          new Metric(
              "Quota resets",
              LocalDate.ofInstant(Instant.ofEpochSecond(reset), ZoneOffset.UTC).toString()));
    }
    JsonNode overage = ProviderJson.node(subscription, "current_overage");
    BigDecimal overageAmount = overage == null ? null : ProviderJson.decimal(overage, "amount");
    if (overageAmount != null) {
      String overageCurrency = ProviderJson.text(overage, "currency");
      metrics.add(
          Metric.money(
              "Current overage",
              overageAmount,
              overageCurrency == null ? null : overageCurrency.toUpperCase()));
    }
    JsonNode invoice = ProviderJson.node(subscription, "next_invoice");
    Long due = invoice == null ? null : ProviderJson.longValue(invoice, "amount_due_cents");
    if (due != null) {
      metrics.add(Metric.money("Next invoice", BigDecimal.valueOf(due, 2), currency));
    }

    List<DailyUsage> daily = List.of();
    String message = null;
    try {
      daily = dailyUsage(context, request.from(), request.to());
    } catch (ProviderCallException exception) {
      message = "Daily usage is unavailable: " + exception.getMessage();
    }
    return ProviderBillingReport.available(currency, null, metrics, daily, message);
  }

  private List<DailyUsage> dailyUsage(CredentialContext context, LocalDate from, LocalDate to) {
    long start = from.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    long end = to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() - 1;
    JsonNode root =
        get(
            context,
            "/usage/character-stats?start_unix="
                + start
                + "&end_unix="
                + end
                + "&aggregation_interval=day");
    JsonNode times = ProviderJson.node(root, "time");
    JsonNode usage = ProviderJson.node(root, "usage");
    if (times == null || usage == null) {
      return List.of();
    }
    Map<LocalDate, BigDecimal> totals = new TreeMap<>();
    for (int index = 0; index < times.size(); index++) {
      BigDecimal sum = BigDecimal.ZERO;
      for (JsonNode series : usage) {
        JsonNode value = series.get(index);
        if (value != null && value.isNumber()) {
          sum = sum.add(value.decimalValue());
        }
      }
      LocalDate day =
          LocalDate.ofInstant(Instant.ofEpochMilli(times.get(index).asLong()), ZoneOffset.UTC);
      totals.merge(day, sum, BigDecimal::add);
    }
    return totals.entrySet().stream()
        .map(entry -> new DailyUsage(entry.getKey(), null, entry.getValue(), "characters"))
        .toList();
  }

  private JsonNode get(CredentialContext context, String path) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, path), Map.of("xi-api-key", context.apiKey()), timeout(context));
    return BillingSupport.json(response, PERMISSION_HINT);
  }
}
