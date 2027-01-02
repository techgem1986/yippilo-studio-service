package com.yippilo.studio.adapters.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.billing.GoogleCloudBillingCredentials;
import com.yippilo.studio.application.provider.billing.ProviderBillingAdapter.Request;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.Metric;
import java.math.BigDecimal;
import java.net.URI;
import java.security.KeyPairGenerator;
import java.time.LocalDate;
import java.util.Base64;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** WireMock contract tests for the provider billing adapters; no real provider is called. */
class ProviderBillingWireMockTest {

  private static final LocalDate FROM = LocalDate.parse("2026-03-01");
  private static final LocalDate TO = LocalDate.parse("2026-03-07");

  private static WireMockServer server;
  private final ProviderHttpTransport transport = new ProviderHttpTransport();

  @BeforeAll
  static void startServer() {
    server = new WireMockServer(options().dynamicPort());
    server.start();
  }

  @AfterAll
  static void stopServer() {
    server.stop();
  }

  @BeforeEach
  void reset() {
    server.resetAll();
  }

  private static String url(String path) {
    return "http://localhost:" + server.port() + path;
  }

  private static Request apiRequest(String basePath) {
    return new Request(
        new CredentialContext(URI.create(url(basePath)), "test-api-key", 10), null, FROM, TO);
  }

  @Test
  void elevenLabsReportsQuotaInvoiceAndDailyCharacters() {
    server.stubFor(
        get(urlPathEqualTo("/v1/user/subscription"))
            .willReturn(
                okJson(
                    """
                    {"tier":"creator","character_count":1500,"character_limit":100000,
                     "currency":"usd","next_invoice":{"amount_due_cents":2200}}""")));
    server.stubFor(
        get(urlPathEqualTo("/v1/usage/character-stats"))
            .willReturn(
                okJson(
                    """
                    {"time":[1772323200000,1772409600000],"usage":{"All":[40,60]}}""")));

    ProviderBillingReport report =
        new ElevenLabsBillingAdapter(transport).fetch(apiRequest("/v1"));

    assertThat(report.status()).isEqualTo(ProviderBillingReport.Status.AVAILABLE);
    assertThat(report.metrics())
        .contains(
            new Metric("Characters used", "1,500 of 100,000"),
            Metric.money("Next invoice", new BigDecimal("22.00"), "USD"));
    assertThat(report.daily())
        .extracting(day -> day.date() + "=" + day.quantity())
        .containsExactly("2026-03-01=40", "2026-03-02=60");
  }

  @Test
  void aRejectedBillingRequestAsksForThePermission() {
    server.stubFor(
        get(urlPathEqualTo("/v1/user/subscription")).willReturn(aResponse().withStatus(401)));

    assertThatThrownBy(() -> new ElevenLabsBillingAdapter(transport).fetch(apiRequest("/v1")))
        .isInstanceOfSatisfying(
            ProviderCallException.class,
            exception ->
                assertThat(exception.failureType())
                    .isEqualTo(ProviderFailureType.AUTHENTICATION))
        .hasMessageContaining("User: Read")
        .hasMessageNotContaining("test-api-key");
  }

  @Test
  void huggingFaceConvertsNanoDollarsAndReadsTheBalance() {
    server.stubFor(
        get(urlPathEqualTo("/api/settings/billing/usage-v2"))
            .willReturn(
                okJson(
                    """
                    {"usage":{"inferenceProviders":{"usedNanoUsd":2500000000,
                     "includedNanoUsd":2000000000,"numRequests":12}}}""")));
    server.stubFor(
        get(urlPathEqualTo("/api/settings/billing/credits"))
            .willReturn(okJson("{\"balanceUsd\":7.5}")));

    ProviderBillingReport report =
        new HuggingFaceBillingAdapter(transport, url("")).fetch(apiRequest("/router"));

    assertThat(report.totalCost()).isEqualByComparingTo("2.5");
    assertThat(report.metrics()).contains(new Metric("Requests", "12"));
    assertThat(report.metrics())
        .filteredOn(metric -> metric.amount() != null)
        .extracting(
            metric -> metric.label() + "=" + metric.amount().stripTrailingZeros().toPlainString())
        .contains("Billable beyond included=0.5", "Credit balance=7.5");
  }

  @Test
  void readsTheExchangeRateAndItsDate() {
    server.stubFor(
        get(urlPathEqualTo("/v1/latest"))
            .willReturn(
                okJson("{\"base\":\"USD\",\"date\":\"2026-03-06\",\"rates\":{\"INR\":91.25}}")));

    var rate = new FrankfurterExchangeRateSource(transport, url("")).latest("USD", "INR");

    assertThat(rate.value()).isEqualByComparingTo("91.25");
    assertThat(rate.date()).isEqualTo(LocalDate.parse("2026-03-06"));
  }

  @Test
  void cloudflareKeepsOnlyWorkersAiChargesInsideTheRange() {
    server.stubFor(
        get(urlPathEqualTo("/accounts/abc/billable-usage"))
            .willReturn(
                okJson(
                    """
                    {"success":true,"result":[
                     {"ServiceName":"Workers AI","ChargePeriodStart":"2026-03-02T00:00:00Z",
                      "BilledCost":0.25,"ConsumedQuantity":900,"ConsumedUnit":"Neurons"},
                     {"ServiceName":"Workers AI","ChargePeriodStart":"2026-02-02T00:00:00Z",
                      "BilledCost":9},
                     {"ServiceName":"R2","ChargePeriodStart":"2026-03-02T00:00:00Z",
                      "BilledCost":5}]}""")));

    ProviderBillingReport report =
        new CloudflareWorkersAiBillingAdapter(transport).fetch(apiRequest("/accounts/abc/ai"));

    assertThat(report.totalCost()).isEqualByComparingTo("0.25");
    assertThat(report.daily()).hasSize(1);
    server.verify(
        getRequestedFor(urlPathEqualTo("/accounts/abc/billable-usage"))
            .withQueryParam("from", equalTo("2026-02-04"))
            .withQueryParam("to", equalTo("2026-03-07")));
  }

  @Test
  void googleExchangesASignedAssertionThenReportsNetCost() throws Exception {
    server.stubFor(
        post(urlPathEqualTo("/token"))
            .willReturn(
                okJson(
                    "{\"access_token\":\"ya29.token\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
    String schema =
        "\"schema\":{\"fields\":[{\"name\":\"day\",\"type\":\"STRING\"},"
            + "{\"name\":\"currency\",\"type\":\"STRING\"},{\"name\":\"sku\",\"type\":\"STRING\"},"
            + "{\"name\":\"unit\",\"type\":\"STRING\"},{\"name\":\"quantity\",\"type\":\"STRING\"},"
            + "{\"name\":\"cost\",\"type\":\"STRING\"},{\"name\":\"credits\",\"type\":\"STRING\"}]}";
    server.stubFor(
        post(urlPathEqualTo("/bigquery/v2/projects/demo-project/queries"))
            .willReturn(
                okJson(
                    "{\"jobComplete\":true,\"totalRows\":\"1\","
                        + "\"jobReference\":{\"projectId\":\"demo-project\",\"jobId\":\"j1\"},"
                        + schema
                        + ",\"rows\":[{\"f\":[{\"v\":\"2026-03-02\"},{\"v\":\"USD\"},"
                        + "{\"v\":\"Label detection\"},{\"v\":\"count\"},{\"v\":\"1200\"},"
                        + "{\"v\":\"1.50\"},{\"v\":\"-0.50\"}]}]}")));
    GoogleCloudBillingClient client = new GoogleCloudBillingClient(url("/token"), url(""));

    ProviderBillingReport report =
        new GoogleCloudVisionBillingAdapter(client)
            .fetch(
                new Request(
                    null,
                    new GoogleCloudBillingCredentials(
                        serviceAccount(), "demo-project.billing.gcp_billing_export_v1_X"),
                    FROM,
                    TO));

    assertThat(report.totalCost()).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(report.metrics())
        .extracting(Metric::label)
        .contains("Label detection");
    server.verify(
        postRequestedFor(urlPathEqualTo("/token")).withRequestBody(containing("jwt-bearer")));
    server.verify(
        postRequestedFor(urlPathEqualTo("/bigquery/v2/projects/demo-project/queries"))
            .withHeader("Authorization", equalTo("Bearer ya29.token"))
            .withRequestBody(containing("Cloud Vision API")));
  }

  @Test
  void rejectsAKeyFileThatIsNotAServiceAccount() {
    GoogleCloudBillingClient client = new GoogleCloudBillingClient();

    assertThatThrownBy(() -> client.inspect("{\"type\":\"authorized_user\"}"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static String serviceAccount() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    String pem =
        "-----BEGIN PRIVATE KEY-----\\n"
            + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
            + "\\n-----END PRIVATE KEY-----\\n";
    return "{\"type\":\"service_account\",\"project_id\":\"demo-project\","
        + "\"client_id\":\"1234567890\",\"private_key_id\":\"key-1\","
        + "\"client_email\":\"billing@demo-project.iam.gserviceaccount.com\","
        + "\"token_uri\":\"https://attacker.example/token\","
        + "\"private_key\":\""
        + pem
        + "\"}";
  }
}
