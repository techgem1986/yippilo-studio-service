package com.yippilo.studio.adapters.provider;

import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.timeout;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.billing.ProviderBillingAdapter;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.DailyUsage;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.Metric;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Workers AI charges from Cloudflare's account billable-usage API. */
@Component
public class CloudflareWorkersAiBillingAdapter implements ProviderBillingAdapter {

  private static final String PERMISSION_HINT =
      "Cloudflare refused the billing request. Add the Account > Billing > Read permission to the API"
          + " token (billable usage is only available for pay-as-you-go accounts)";

  private final ProviderHttpTransport transport;

  public CloudflareWorkersAiBillingAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "cloudflare_workers_ai";
  }

  @Override
  public String consoleUrl() {
    return "https://dash.cloudflare.com/?to=/:account/billing";
  }

  @Override
  public ProviderBillingReport fetch(Request request) {
    CredentialContext context = request.apiCredential();
    String base = context.baseUrl().toString().replaceAll("/+$", "").replaceAll("/ai$", "");
    if (base.contains(CloudflareWorkersAiProviderAdapter.ACCOUNT_PLACEHOLDER)) {
      return ProviderBillingReport.withStatus(
          ProviderBillingReport.Status.NOT_CONFIGURED,
          "Set your Cloudflare account id in the provider Base URL.");
    }
    // Cloudflare returns nothing unless the range includes the billing cycle anchor day.
    LocalDate queryFrom =
        request.from().isAfter(request.to().minusDays(31))
            ? request.to().minusDays(31)
            : request.from();
    ProviderHttpTransport.Response response =
        transport.get(
            URI.create(base + "/billable-usage?from=" + queryFrom + "&to=" + request.to()),
            ProviderJson.bearer(context.apiKey()),
            timeout(context));
    JsonNode records = ProviderJson.node(BillingSupport.json(response, PERMISSION_HINT), "result");

    Map<LocalDate, BigDecimal> costs = new TreeMap<>();
    Map<LocalDate, BigDecimal> quantities = new TreeMap<>();
    String currency = "USD";
    String unit = null;
    BigDecimal total = BigDecimal.ZERO;
    BigDecimal consumed = BigDecimal.ZERO;
    if (records != null) {
      for (JsonNode record : records) {
        String service =
            (ProviderJson.text(record, "ServiceName")
                    + " "
                    + ProviderJson.text(record, "ServiceFamilyName"))
                .toLowerCase(Locale.ROOT);
        String start = ProviderJson.text(record, "ChargePeriodStart");
        if (!service.contains("workers ai") || start == null || start.length() < 10) {
          continue;
        }
        LocalDate day = LocalDate.parse(start.substring(0, 10));
        if (day.isBefore(request.from()) || day.isAfter(request.to())) {
          continue;
        }
        BigDecimal cost = ProviderJson.decimal(record, "BilledCost");
        if (cost == null) {
          cost = ProviderJson.decimal(record, "ContractedCost");
        }
        cost = cost == null ? BigDecimal.ZERO : cost;
        BigDecimal quantity = ProviderJson.decimal(record, "ConsumedQuantity");
        quantity = quantity == null ? BigDecimal.ZERO : quantity;
        costs.merge(day, cost, BigDecimal::add);
        quantities.merge(day, quantity, BigDecimal::add);
        total = total.add(cost);
        consumed = consumed.add(quantity);
        String recordCurrency = ProviderJson.text(record, "BillingCurrency");
        currency = recordCurrency == null ? currency : recordCurrency;
        String recordUnit = ProviderJson.text(record, "ConsumedUnit");
        unit = recordUnit == null ? unit : recordUnit;
      }
    }

    List<DailyUsage> daily = new ArrayList<>();
    for (Map.Entry<LocalDate, BigDecimal> entry : costs.entrySet()) {
      daily.add(
          new DailyUsage(entry.getKey(), entry.getValue(), quantities.get(entry.getKey()), unit));
    }
    List<Metric> metrics =
        daily.isEmpty()
            ? List.of()
            : List.of(
                new Metric(
                    "Consumed",
                    BillingSupport.count(consumed.longValue()) + (unit == null ? "" : " " + unit)));
    return ProviderBillingReport.available(
        currency,
        total,
        metrics,
        daily,
        daily.isEmpty() ? "Cloudflare reports no Workers AI charges in this range." : null);
  }
}
