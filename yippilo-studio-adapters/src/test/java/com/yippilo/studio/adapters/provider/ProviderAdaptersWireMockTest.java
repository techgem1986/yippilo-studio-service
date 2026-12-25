package com.yippilo.studio.adapters.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.DiscoveredModel;
import com.yippilo.studio.application.provider.ai.ImageGenerationProvider;
import com.yippilo.studio.application.provider.ai.ModelDiscovery;
import com.yippilo.studio.application.provider.ai.SpeechGenerationProvider;
import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider;
import com.yippilo.studio.application.provider.ai.TextGenerationProvider;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.DiscoverySource;
import com.yippilo.studio.domain.provider.ValidationStatus;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** WireMock contract tests for every provider adapter (no paid or real provider calls). */
class ProviderAdaptersWireMockTest {

  private static WireMockServer server;
  private static final ProviderHttpTransport TRANSPORT = new ProviderHttpTransport();

  @BeforeAll
  static void startServer() {
    server = new WireMockServer(options().dynamicPort().usingFilesUnderClasspath("wiremock"));
    server.start();
  }

  @AfterAll
  static void stopServer() {
    server.stop();
  }

  @BeforeEach
  void resetStubs() {
    server.resetAll();
  }

  private static CredentialContext context(String basePath) {
    return new CredentialContext(
        URI.create("http://localhost:" + server.port() + basePath), "test-key-12345678", 5);
  }

  private static String fixture(String name) {
    try {
      return Files.readString(Path.of("src/test/resources/wiremock", name));
    } catch (IOException exception) {
      throw new UncheckedIOException("Could not read WireMock fixture " + name, exception);
    }
  }

  @Test
  void openAiCompatibleAdapterValidatesDiscoversGeneratesTextAndImages() {
    server.stubFor(
        get(urlPathEqualTo("/v1/models"))
            .withHeader("Authorization", equalTo("Bearer test-key-12345678"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("openai-models.json"))));
    server.stubFor(
        post(urlPathEqualTo("/v1/chat/completions"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("openai-chat-completion.json"))));
    server.stubFor(
        post(urlPathEqualTo("/v1/images/generations"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("openai-image-generation.json"))));

    OpenAiCompatibleProviderAdapter adapter = new OpenAiCompatibleProviderAdapter(TRANSPORT);
    CredentialContext ctx = context("/v1");
    assertThat(adapter.providerCode()).isEqualTo("openai_compatible");
    assertThat(adapter.customEndpoint()).isTrue();
    assertThat(adapter.validate(ctx).status()).isEqualTo(ValidationStatus.VALID);

    ModelDiscovery discovery = adapter.discoverModels(ctx);
    assertThat(discovery.source()).isEqualTo(DiscoverySource.REMOTE_API);
    assertThat(discovery.models())
        .extracting(DiscoveredModel::externalModelId)
        .containsExactly("gpt-4o-mini", "dall-e-3");
    assertThat(discovery.models().get(1).capabilities()).containsExactly(Capability.IMAGE);

    TextGenerationProvider.TextGenerationResult text =
        adapter.generate(
            new TextGenerationProvider.TextGenerationRequest(
                ctx, "gpt-4o-mini", "Be brief", "Say hello", 100, "req-1"));
    assertThat(text.text()).isEqualTo("Hello from the stub");
    assertThat(text.usage().inputTokens()).isEqualTo(12);
    assertThat(text.usage().outputTokens()).isEqualTo(5);
    assertThat(text.providerRequestId()).isEqualTo("chatcmpl-1");

    ImageGenerationProvider.ImageGenerationResult image =
        adapter.generate(
            new ImageGenerationProvider.ImageGenerationRequest(
                ctx, "dall-e-3", "a cat", 512, 512, "req-2"));
    assertThat(new String(image.imageBytes(), StandardCharsets.UTF_8)).isEqualTo("hello");
    assertThat(image.mimeType()).isEqualTo("image/png");

    server.resetAll();
    server.stubFor(get(urlPathEqualTo("/v1/models")).willReturn(aResponse().withStatus(401)));
    assertThat(adapter.validate(ctx).status()).isEqualTo(ValidationStatus.INVALID);
  }

  @Test
  void googleGeminiAdapterDiscoversModelsGeneratesTextAndImage() {
    server.stubFor(
        get(urlPathEqualTo("/v1beta/models"))
            .withHeader("x-goog-api-key", equalTo("test-key-12345678"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("gemini-models.json"))));
    server.stubFor(
        post(urlPathEqualTo("/v1beta/models/gemini-2.5-flash:generateContent"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("gemini-generate-content.json"))));
    server.stubFor(
        post(urlPathEqualTo("/v1beta/models/imagen-4.0-generate-001:predict"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("gemini-image-predict.json"))));

    GoogleGeminiProviderAdapter adapter = new GoogleGeminiProviderAdapter(TRANSPORT);
    CredentialContext ctx = context("");
    assertThat(adapter.supportedCapabilities())
        .containsExactlyInAnyOrder(Capability.TEXT, Capability.IMAGE, Capability.VIDEO);
    assertThat(adapter.validate(ctx).status()).isEqualTo(ValidationStatus.VALID);

    ModelDiscovery discovery = adapter.discoverModels(ctx);
    assertThat(discovery.source()).isEqualTo(DiscoverySource.REMOTE_API);
    assertThat(discovery.models()).hasSize(2);
    DiscoveredModel flash = discovery.models().get(0);
    assertThat(flash.externalModelId()).isEqualTo("gemini-2.5-flash");
    assertThat(flash.pricing()).containsKey("inputPer1k");

    TextGenerationProvider.TextGenerationResult text =
        adapter.generate(
            new TextGenerationProvider.TextGenerationRequest(
                ctx, "gemini-2.5-flash", "System", "Hello", 128, "req-1"));
    assertThat(text.text()).isEqualTo("Gemini says hi");
    assertThat(text.usage().inputTokens()).isEqualTo(10);
    assertThat(text.providerRequestId()).isEqualTo("resp-1");

    ImageGenerationProvider.ImageGenerationResult image =
        adapter.generate(
            new ImageGenerationProvider.ImageGenerationRequest(
                ctx, "imagen-4.0-generate-001", "a cat", 1024, 1024, "req-2"));
    assertThat(new String(image.imageBytes(), StandardCharsets.UTF_8)).isEqualTo("hello");
  }

  @Test
  void openRouterAdapterParsesPricingAndCredits() {
    server.stubFor(
        get(urlPathEqualTo("/api/v1/models"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("openrouter-models.json"))));
    server.stubFor(
        get(urlPathEqualTo("/api/v1/credits"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("openrouter-credits.json"))));

    OpenRouterProviderAdapter adapter = new OpenRouterProviderAdapter(TRANSPORT);
    assertThat(adapter.customEndpoint()).isFalse();
    CredentialContext ctx = context("/api/v1");
    ModelDiscovery discovery = adapter.discoverModels(ctx);
    assertThat(discovery.source()).isEqualTo(DiscoverySource.REMOTE_API);
    assertThat(discovery.models()).hasSize(2);
    DiscoveredModel textModel = discovery.models().get(0);
    assertThat(textModel.externalModelId()).isEqualTo("openai/gpt-4o-mini");
    assertThat(textModel.capabilities()).containsExactly(Capability.TEXT);
    assertThat((BigDecimal) textModel.pricing().get("inputPer1k"))
        .isEqualByComparingTo(new BigDecimal("0.001"));
    DiscoveredModel imageModel = discovery.models().get(1);
    assertThat(imageModel.capabilities()).containsExactly(Capability.IMAGE);
    assertThat((BigDecimal) imageModel.pricing().get("perImage"))
        .isEqualByComparingTo(new BigDecimal("0.04"));

    var balance = adapter.fetchBalance(ctx);
    assertThat(balance).isPresent();
    assertThat(balance.get().balance()).isEqualByComparingTo(new BigDecimal("10.25"));
    assertThat(balance.get().currency()).isEqualTo("USD");
  }

  @Test
  void deepgramAdapterTranscribesAndSynthesizesWithTokenAuth() {
    server.stubFor(
        get(urlPathEqualTo("/dg/v1/projects"))
            .withHeader("Authorization", equalTo("Token test-key-12345678"))
            .willReturn(aResponse().withStatus(200).withBody("{}")));
    server.stubFor(
        get(urlPathEqualTo("/dg/v1/models"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("deepgram-models.json"))));
    server.stubFor(
        post(urlPathEqualTo("/dg/v1/listen"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("deepgram-listen.json"))));
    server.stubFor(
        post(urlPathEqualTo("/dg/v1/speak"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "audio/mpeg")
                    .withBody(new byte[] {1, 2, 3})));

    DeepgramProviderAdapter adapter = new DeepgramProviderAdapter(TRANSPORT);
    CredentialContext ctx = context("/dg/v1");
    assertThat(adapter.validate(ctx).status()).isEqualTo(ValidationStatus.VALID);
    ModelDiscovery discovery = adapter.discoverModels(ctx);
    assertThat(discovery.source()).isEqualTo(DiscoverySource.REMOTE_API);
    assertThat(discovery.models())
        .extracting(DiscoveredModel::modelType)
        .containsExactly(Capability.TRANSCRIBE, Capability.SPEECH);

    SpeechRecognitionProvider.TranscriptionResult transcription =
        adapter.transcribe(
            new SpeechRecognitionProvider.TranscriptionRequest(
                ctx, "nova-3", new byte[] {4, 5}, "audio/wav", "en", "req-1"));
    assertThat(transcription.transcript()).isEqualTo("hello world");
    assertThat(transcription.language()).isEqualTo("en");
    assertThat(transcription.providerRequestId()).isEqualTo("dg-1");

    SpeechGenerationProvider.SpeechGenerationResult speech =
        adapter.generate(
            new SpeechGenerationProvider.SpeechGenerationRequest(
                ctx, "aura-asteria-en", "hello", "voice", "req-2"));
    assertThat(speech.audioBytes()).containsExactly(1, 2, 3);
    assertThat(speech.mimeType()).isEqualTo("audio/mpeg");
  }

  @Test
  void elevenLabsAdapterValidatesDiscoversSpeechAndBalance() {
    server.stubFor(
        get(urlPathEqualTo("/el/v1/user"))
            .withHeader("xi-api-key", equalTo("test-key-12345678"))
            .willReturn(aResponse().withStatus(200).withBody("{}")));
    server.stubFor(
        get(urlPathEqualTo("/el/v1/models"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("elevenlabs-models.json"))));
    server.stubFor(
        get(urlPathEqualTo("/el/v1/user/subscription"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("elevenlabs-subscription.json"))));
    server.stubFor(
        post(urlPathEqualTo("/el/v1/text-to-speech/eleven_multilingual_v2"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "audio/mpeg")
                    .withBody(new byte[] {7, 8})));

    ElevenLabsProviderAdapter adapter = new ElevenLabsProviderAdapter(TRANSPORT);
    CredentialContext ctx = context("/el/v1");
    assertThat(adapter.validate(ctx).status()).isEqualTo(ValidationStatus.VALID);
    ModelDiscovery discovery = adapter.discoverModels(ctx);
    assertThat(discovery.source()).isEqualTo(DiscoverySource.REMOTE_API);
    assertThat(discovery.models())
        .extracting(DiscoveredModel::modelType)
        .containsExactly(Capability.SPEECH, Capability.MUSIC);

    var balance = adapter.fetchBalance(ctx);
    assertThat(balance).isPresent();
    assertThat(balance.get().balance()).isEqualByComparingTo(new BigDecimal("750"));
    assertThat(balance.get().unit()).isEqualTo("characters");

    SpeechGenerationProvider.SpeechGenerationResult speech =
        adapter.generate(
            new SpeechGenerationProvider.SpeechGenerationRequest(
                ctx, "eleven_multilingual_v2", "hello", null, "req-1"));
    assertThat(speech.audioBytes()).containsExactly(7, 8);
  }

  @Test
  void pollinationsAndHuggingFaceAdaptersImplementTheirDeclaredCapabilities() {
    server.stubFor(
        get(urlPathMatching("/prompt/.*"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "image/jpeg")
                    .withBody(new byte[] {9, 9})));
    server.stubFor(
        post(urlPathMatching("/models/.*"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("huggingface-text.json"))));

    PollinationsProviderAdapter pollinations = new PollinationsProviderAdapter(TRANSPORT);
    CredentialContext pollinationsCtx = context("");
    assertThat(pollinations.discoverModels(pollinationsCtx).source())
        .isEqualTo(DiscoverySource.STATIC_CATALOG);
    ImageGenerationProvider.ImageGenerationResult image =
        pollinations.generate(
            new ImageGenerationProvider.ImageGenerationRequest(
                pollinationsCtx, "flux", "a cat", 512, 512, "req-1"));
    assertThat(image.imageBytes()).containsExactly(9, 9);
    assertThat(image.mimeType()).isEqualTo("image/jpeg");

    HuggingFaceProviderAdapter huggingFace = new HuggingFaceProviderAdapter(TRANSPORT);
    CredentialContext hfCtx = context("");
    assertThat(huggingFace.discoverModels(hfCtx).source())
        .isEqualTo(DiscoverySource.STATIC_CATALOG);
    TextGenerationProvider.TextGenerationResult text =
        huggingFace.generate(
            new TextGenerationProvider.TextGenerationRequest(
                hfCtx, "meta-llama/Llama-3.1-8B-Instruct", null, "Hello", 64, "req-2"));
    assertThat(text.text()).isEqualTo("HF says hi");
  }
}
