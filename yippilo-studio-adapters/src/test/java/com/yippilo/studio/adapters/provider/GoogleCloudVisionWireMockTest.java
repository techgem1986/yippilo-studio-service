package com.yippilo.studio.adapters.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.ImageAnalysisProvider;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import com.yippilo.studio.domain.provider.ValidationStatus;
import java.net.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * WireMock contract test for the Google Cloud Vision OCR adapter (P2.3, REQ-VQ-03): request shape,
 * text detection parsing, the confidence it reports, and a rejected key. No real, paid call.
 */
class GoogleCloudVisionWireMockTest {

  private static WireMockServer server;
  private final GoogleCloudVisionProviderAdapter adapter =
      new GoogleCloudVisionProviderAdapter(new ProviderHttpTransport());

  private static CredentialContext context() {
    return new CredentialContext(
        URI.create("http://localhost:" + server.port()), "test-api-key", 10);
  }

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

  @Test
  void readsTheDetectedTextWithTheMeanConfidenceOfItsWords() {
    server.stubFor(
        post(urlPathEqualTo("/v1/images:annotate"))
            .withQueryParam("key", containing("test-api-key"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {"responses":[{"textAnnotations":[
                          {"description":"FOLLOW FOR MORE\\n"},
                          {"description":"FOLLOW","confidence":0.90},
                          {"description":"FOR","confidence":0.95},
                          {"description":"MORE","confidence":0.93}
                        ]}],"requestId":"vision-req-1"}
                        """)));

    ImageAnalysisProvider.ImageAnalysisResult result =
        adapter.analyse(
            new ImageAnalysisProvider.ImageAnalysisRequest(
                context(),
                GoogleCloudVisionProviderAdapter.OCR_MODEL_ID,
                new byte[] {1, 2, 3},
                "image/png",
                "en",
                "req-1"));

    assertThat(result.textFree()).isFalse();
    assertThat(result.detections()).hasSize(1);
    assertThat(result.detections().get(0).text()).isEqualTo("FOLLOW FOR MORE");
    assertThat(result.detections().get(0).confidence())
        .isCloseTo(0.9267, org.assertj.core.data.Offset.offset(0.01));
    assertThat(result.providerRequestId()).isEqualTo("vision-req-1");
    server.verify(
        postRequestedFor(urlPathEqualTo("/v1/images:annotate"))
            .withQueryParam("key", containing("test-api-key"))
            .withRequestBody(containing("\"type\":\"TEXT_DETECTION\""))
            .withRequestBody(containing("\"languageHints\":[\"en\"]")));
  }

  @Test
  void aPictureWithoutTextIsTextFree() {
    server.stubFor(
        post(urlPathEqualTo("/v1/images:annotate"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"responses\":[{}]}")));

    ImageAnalysisProvider.ImageAnalysisResult result =
        adapter.analyse(
            new ImageAnalysisProvider.ImageAnalysisRequest(
                context(),
                GoogleCloudVisionProviderAdapter.OCR_MODEL_ID,
                new byte[] {4},
                "image/png",
                null,
                null));

    assertThat(result.textFree()).isTrue();
    assertThat(result.detections()).isEmpty();
  }

  @Test
  void aRejectedKeyIsAnAuthenticationFailureAndCredentialValidationSaysSo() {
    server.stubFor(
        post(urlPathEqualTo("/v1/images:annotate"))
            .willReturn(
                aResponse()
                    .withStatus(403)
                    .withBody(
                        """
                        {"error":{"code":403,"details":[{"reason":"API_KEY_INVALID"}]}}
                        """)));

    assertThatThrownBy(() ->
            adapter.analyse(
                new ImageAnalysisProvider.ImageAnalysisRequest(
                    context(),
                    GoogleCloudVisionProviderAdapter.OCR_MODEL_ID,
                    new byte[] {1},
                    "image/png",
                    null,
                    null)))
        .isInstanceOf(ProviderCallException.class)
        .satisfies(failure ->
            assertThat(((ProviderCallException) failure).failureType())
                .isEqualTo(ProviderFailureType.AUTHENTICATION));

    assertThat(adapter.validate(context()).status()).isEqualTo(ValidationStatus.INVALID);
    assertThat(adapter.health(context()).status()).isEqualTo(HealthStatus.DOWN);
  }

  @Test
  void serviceDisabled403ExplainsTheProjectConfigurationInsteadOfRejectingTheKey() {
    server.stubFor(
        post(urlPathEqualTo("/v1/images:annotate"))
            .willReturn(
                aResponse()
                    .withStatus(403)
                    .withBody(
                        """
                        {"error":{"code":403,"status":"PERMISSION_DENIED","details":[
                          {"reason":"SERVICE_DISABLED"}
                        ]}}
                        """)));

    var validation = adapter.validate(context());
    assertThat(validation.status()).isEqualTo(ValidationStatus.UNVALIDATED);
    assertThat(validation.detail()).contains("Enable the Cloud Vision API");

    var health = adapter.health(context());
    assertThat(health.status()).isEqualTo(HealthStatus.DOWN);
    assertThat(health.detail()).contains("Enable the Cloud Vision API");
  }

  @Test
  void theCatalogAdvertisesOnlyVisionWithAPerImagePrice() {
    assertThat(adapter.supportedCapabilities()).containsExactly(Capability.VISION);
    assertThat(adapter.staticCatalogModels())
        .hasSize(1)
        .allSatisfy(model -> {
          assertThat(model.capabilities()).containsExactly(Capability.VISION);
          assertThat(model.pricing()).containsKey("perImage");
        });
  }
}
