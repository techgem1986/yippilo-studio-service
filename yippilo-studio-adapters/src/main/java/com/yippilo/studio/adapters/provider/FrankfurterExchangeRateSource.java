package com.yippilo.studio.adapters.provider;

import com.yippilo.studio.application.analytics.port.ExchangeRateSource;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Daily European Central Bank reference rates from the Frankfurter API (no key required). */
@Component
public class FrankfurterExchangeRateSource implements ExchangeRateSource {

  private final ProviderHttpTransport transport;
  private final String baseUrl;

  @Autowired
  public FrankfurterExchangeRateSource(ProviderHttpTransport transport) {
    this(transport, "https://api.frankfurter.dev");
  }

  FrankfurterExchangeRateSource(ProviderHttpTransport transport, String baseUrl) {
    this.transport = transport;
    this.baseUrl = baseUrl;
  }

  @Override
  public Rate latest(String base, String quote) {
    ProviderHttpTransport.Response response =
        transport.get(
            URI.create(baseUrl + "/v1/latest?base=" + base + "&symbols=" + quote),
            Map.of(),
            Duration.ofSeconds(5));
    JsonNode root = BillingSupport.json(response, "The exchange rate service refused the request");
    JsonNode rates = ProviderJson.node(root, "rates");
    BigDecimal value = rates == null ? null : ProviderJson.decimal(rates, quote);
    String date = ProviderJson.text(root, "date");
    if (value == null || value.signum() <= 0 || date == null) {
      throw new IllegalStateException("The exchange rate response had no usable rate.");
    }
    return new Rate(value, LocalDate.parse(date));
  }
}
