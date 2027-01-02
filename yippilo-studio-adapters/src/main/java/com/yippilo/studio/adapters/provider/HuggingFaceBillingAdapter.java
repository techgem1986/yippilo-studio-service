package com.yippilo.studio.adapters.provider;

import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.billing.ProviderBillingAdapter;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.Metric;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Hugging Face Inference Providers spend and credit balance from the Hub billing API (not the
 * inference router the key is otherwise used with).
 */
@Component
public class HuggingFaceBillingAdapter implements ProviderBillingAdapter {

  private static final String PERMISSION_HINT =
      "Hugging Face refused the billing request. Use a token with billing read access (a classic"
          + " read token, or enable Billing read on a fine-grained token)";

  private final ProviderHttpTransport transport;
  private final String hubUrl;

  @Autowired
  public HuggingFaceBillingAdapter(ProviderHttpTransport transport) {
    this(transport, "https://huggingface.co");
  }

  HuggingFaceBillingAdapter(ProviderHttpTransport transport, String hubUrl) {
    this.transport = transport;
    this.hubUrl = hubUrl;
  }

  @Override
  public String providerCode() {
    return "huggingface";
  }

  @Override
  public String consoleUrl() {
    return "https://huggingface.co/settings/billing";
  }

  @Override
  public ProviderBillingReport fetch(Request request) {
    String apiKey = request.apiCredential().apiKey();
    long start = request.from().atStartOfDay(ZoneOffset.UTC).toEpochSecond();
    long end = request.to().plusDays(1).atStartOfDay(ZoneOffset.UTC).toEpochSecond() - 1;
    JsonNode root =
        get("/api/settings/billing/usage-v2?startDate=" + start + "&endDate=" + end, apiKey);
    JsonNode inference =
        ProviderJson.node(ProviderJson.node(root, "usage"), "inferenceProviders");
    if (inference == null) {
      return ProviderBillingReport.withStatus(
          ProviderBillingReport.Status.UNAVAILABLE,
          "Hugging Face returned no inference billing data.");
    }

    BigDecimal used = fromNano(inference, "usedNanoUsd");
    BigDecimal included = fromNano(inference, "includedNanoUsd");
    BigDecimal limit = fromNano(inference, "limitNanoUsd");
    Long requests = ProviderJson.longValue(inference, "numRequests");

    List<Metric> metrics = new ArrayList<>();
    if (used != null && included != null) {
      metrics.add(Metric.money("Included usage", included, "USD"));
      metrics.add(
          Metric.money(
              "Billable beyond included",
              used.subtract(included).max(BigDecimal.ZERO),
              "USD"));
    }
    if (requests != null) {
      metrics.add(new Metric("Requests", BillingSupport.count(requests)));
    }
    if (limit != null && limit.signum() > 0) {
      metrics.add(Metric.money("Spending limit", limit, "USD"));
    }
    try {
      JsonNode credits = get("/api/settings/billing/credits", apiKey);
      BigDecimal balance = ProviderJson.decimal(credits, "balanceUsd");
      if (balance != null) {
        metrics.add(Metric.money("Credit balance", balance, "USD"));
      }
    } catch (ProviderCallException ignored) {
      // The balance is supplementary; the usage report above is still valid without it.
    }
    return ProviderBillingReport.available("USD", used, metrics, List.of(), null);
  }

  private static BigDecimal fromNano(JsonNode node, String field) {
    BigDecimal nano = ProviderJson.decimal(node, field);
    return nano == null ? null : nano.movePointLeft(9);
  }

  private JsonNode get(String path, String apiKey) {
    ProviderHttpTransport.Response response =
        transport.get(
            URI.create(hubUrl + path),
            ProviderJson.bearer(apiKey),
            Duration.ofSeconds(BillingSupport.TIMEOUT_SECONDS));
    return BillingSupport.json(response, PERMISSION_HINT);
  }
}
