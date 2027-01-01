package com.yippilo.studio.adapters.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.DiscoveredModel;
import com.yippilo.studio.application.provider.ai.ImageGenerationProvider;
import com.yippilo.studio.application.provider.ai.ModelDiscovery;
import com.yippilo.studio.application.provider.ai.MusicGenerationProvider;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.ai.SpeechGenerationProvider;
import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider;
import com.yippilo.studio.application.provider.ai.TextGenerationProvider;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.DiscoverySource;
import com.yippilo.studio.domain.provider.HealthStatus;
import com.yippilo.studio.domain.provider.ValidationStatus;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import javax.imageio.ImageIO;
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

  /** A tiny valid PNG so the adapter can read real image dimensions back from the response. */
  private static byte[] png(int width, int height) {
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      ImageIO.write(image, "png", out);
      return out.toByteArray();
    } catch (IOException exception) {
      throw new UncheckedIOException("Could not encode a test PNG", exception);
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
    assertThat(discovery.models()).hasSize(4);
    DiscoveredModel flash = discovery.models().get(0);
    assertThat(flash.externalModelId()).isEqualTo("gemini-2.5-flash");
    assertThat(flash.pricing()).containsKey("inputPer1k");
    DiscoveredModel flashLite = discovery.models().get(2);
    assertThat(flashLite.externalModelId()).isEqualTo("gemini-3.5-flash-lite");
    assertThat(flashLite.capabilities()).containsExactly(Capability.TEXT);
    assertThat(flashLite.pricing()).containsKey("inputPer1k");
    assertThat(flashLite.pricing().get("note").toString()).contains("approximate");
    DiscoveredModel veo = discovery.models().get(3);
    assertThat(veo.capabilities()).containsExactly(Capability.VIDEO);
    assertThat(veo.pricing()).doesNotContainKey("inputPer1k");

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
                ctx, "aura-asteria-en", "hello", "voice", null, "req-2"));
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
        get(urlPathEqualTo("/el/v1/voices"))
            .withHeader("xi-api-key", equalTo("test-key-12345678"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"voices\":[{\"voice_id\":\"voice-1\",\"name\":\"Rachel\"}]}")));
    server.stubFor(
        post(urlPathEqualTo("/el/v1/text-to-speech/voice-1"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "audio/mpeg")
                    .withBody(new byte[] {7, 8})));
    server.stubFor(
        post(urlPathEqualTo("/el/v1/music"))
            .withRequestBody(containing("\"model_id\":\"music_v1\""))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "audio/mpeg")
                    .withBody(new byte[] {9, 10})));

    ElevenLabsProviderAdapter adapter = new ElevenLabsProviderAdapter(TRANSPORT);
    CredentialContext ctx = context("/el/v1");
    assertThat(adapter.validate(ctx).status()).isEqualTo(ValidationStatus.VALID);
    ModelDiscovery discovery = adapter.discoverModels(ctx);
    assertThat(discovery.source()).isEqualTo(DiscoverySource.REMOTE_API);
    // /v1/models never lists the music models; the static music catalog entry is merged in so a
    // MUSIC_GENERATION route can actually be configured.
    assertThat(discovery.models())
        .extracting(DiscoveredModel::externalModelId, DiscoveredModel::modelType)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("eleven_multilingual_v2", Capability.SPEECH),
            org.assertj.core.groups.Tuple.tuple("music_v1", Capability.MUSIC));

    var balance = adapter.fetchBalance(ctx);
    assertThat(balance).isPresent();
    assertThat(balance.get().balance()).isEqualByComparingTo(new BigDecimal("750"));
    assertThat(balance.get().unit()).isEqualTo("characters");

    SpeechGenerationProvider.SpeechGenerationResult speech =
        adapter.generate(
            new SpeechGenerationProvider.SpeechGenerationRequest(
                ctx, "eleven_multilingual_v2", "hello", null, null, "req-1"));
    assertThat(speech.audioBytes()).containsExactly(7, 8);

    // A multilingual model receives the narration language; other models must not get the field.
    SpeechGenerationProvider.SpeechGenerationResult spanish =
        adapter.generate(
            new SpeechGenerationProvider.SpeechGenerationRequest(
                ctx, "eleven_multilingual_v2", "hola", null, "es", "req-3"));
    assertThat(spanish.audioBytes()).containsExactly(7, 8);
    adapter.generate(
        new SpeechGenerationProvider.SpeechGenerationRequest(
            ctx, "eleven_monolingual_v1", "hello", null, "es", "req-4"));
    server.verify(
        1,
        postRequestedFor(urlPathEqualTo("/el/v1/text-to-speech/voice-1"))
            .withRequestBody(containing("\"language_code\":\"es\"")));

    MusicGenerationProvider.MusicGenerationResult music =
        adapter.generate(
            new MusicGenerationProvider.MusicGenerationRequest(
                ctx, "music_v1", "upbeat lo-fi bed", 2, "req-2"));
    assertThat(music.audioBytes()).containsExactly(9, 10);
    assertThat(music.mimeType()).isEqualTo("audio/mpeg");
  }

  @Test
  void pollinationsAdapterImplementsDeclaredImageCapability() {
    server.stubFor(
        get(urlPathMatching("/prompt/.*"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "image/jpeg")
                    .withBody(new byte[] {9, 9})));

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
  }

  @Test
  void huggingFaceRouterAdapterValidatesDiscoversAndGenerates() {
    server.stubFor(
        post(urlPathEqualTo("/hf/v1/chat/completions"))
            .withHeader("Authorization", equalTo("Bearer test-key-12345678"))
            .withRequestBody(containing("__yippilo_validation_probe__"))
            .atPriority(1)
            .willReturn(
                aResponse()
                    .withStatus(404)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"error\":\"model_not_found\"}")));
    server.stubFor(
        post(urlPathEqualTo("/hf/v1/chat/completions"))
            .withRequestBody(containing("meta-llama/Llama-3.1-8B-Instruct"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("huggingface-chat-completion.json"))));
    server.stubFor(
        get(urlPathEqualTo("/hf/v1/models"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("huggingface-router-models.json"))));
    server.stubFor(
        post(urlPathEqualTo("/hf/hf-inference/models/black-forest-labs/FLUX.1-schnell"))
            .withRequestBody(containing("\"inputs\":\"a cat\""))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "image/png")
                    .withBody(new byte[] {5, 6})));

    HuggingFaceProviderAdapter adapter = new HuggingFaceProviderAdapter(TRANSPORT);
    CredentialContext ctx = context("/hf");
    assertThat(adapter.defaultBaseUrl()).isEqualTo("https://router.huggingface.co");
    var validation = adapter.validate(ctx);
    assertThat(validation.status()).isEqualTo(ValidationStatus.VALID);
    assertThat(validation.detail()).contains("accepted the token").contains("404");
    assertThat(adapter.health(ctx).status()).isEqualTo(HealthStatus.HEALTHY);

    ModelDiscovery discovery = adapter.discoverModels(ctx);
    assertThat(discovery.source()).isEqualTo(DiscoverySource.REMOTE_API);
    assertThat(discovery.models())
        .extracting(DiscoveredModel::externalModelId)
        .containsExactly("meta-llama/Llama-3.1-8B-Instruct", "no-pricing/model");
    assertThat(discovery.models().get(0).capabilities()).containsExactly(Capability.TEXT);
    assertThat((BigDecimal) discovery.models().get(0).pricing().get("inputPer1k"))
        .isEqualByComparingTo("0.0003");
    assertThat((BigDecimal) discovery.models().get(0).pricing().get("outputPer1k"))
        .isEqualByComparingTo("0.0012");
    assertThat(discovery.models().get(0).pricing().get("note").toString()).contains("DeepInfra");
    assertThat(discovery.models().get(1).pricing()).containsKey("note");

    TextGenerationProvider.TextGenerationResult text =
        adapter.generate(
            new TextGenerationProvider.TextGenerationRequest(
                ctx, "meta-llama/Llama-3.1-8B-Instruct", "Be brief", "Hello", 64, "req-1"));
    assertThat(text.text()).isEqualTo("Hello from the HF router");
    assertThat(text.usage().inputTokens()).isEqualTo(9);
    assertThat(text.usage().outputTokens()).isEqualTo(4);
    assertThat(text.providerRequestId()).isEqualTo("chatcmpl-hf-router");

    ImageGenerationProvider.ImageGenerationResult image =
        adapter.generate(
            new ImageGenerationProvider.ImageGenerationRequest(
                ctx, "black-forest-labs/FLUX.1-schnell", "a cat", 256, 256, "req-2"));
    assertThat(image.imageBytes()).containsExactly(5, 6);
    assertThat(image.mimeType()).isEqualTo("image/png");

    server.resetAll();
    server.stubFor(
        post(urlPathEqualTo("/hf/v1/chat/completions"))
            .willReturn(
                aResponse()
                    .withStatus(401)
                    .withBody("{\"error\":\"Invalid username or password.\"}")));
    var rejected = adapter.validate(ctx);
    assertThat(rejected.status()).isEqualTo(ValidationStatus.INVALID);
    assertThat(rejected.detail()).contains("Inference Providers");
    assertThat(adapter.health(ctx).status()).isEqualTo(HealthStatus.DOWN);
  }

  @Test
  void cloudflareWorkersAiAdapterDiscoversModelsRunsTextImagesAndGuardsPlaceholder() {
    server.stubFor(
        get(urlPathEqualTo("/client/v4/accounts/test-account/ai/models/search"))
            .withHeader("Authorization", equalTo("Bearer test-key-12345678"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("cloudflare-models-search.json"))));
    server.stubFor(
        post(urlPathEqualTo(
                "/client/v4/accounts/test-account/ai/run/@cf/meta/llama-3.1-8b-instruct"))
            .withHeader("Authorization", equalTo("Bearer test-key-12345678"))
            .withRequestBody(containing("\"max_tokens\":64"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("cloudflare-text-run.json"))));
    server.stubFor(
        post(urlPathEqualTo(
                "/client/v4/accounts/test-account/ai/run/"
                    + "@cf/stabilityai/stable-diffusion-xl-base-1.0"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "image/png")
                    .withBody("PNGDATA")));
    server.stubFor(
        post(urlPathEqualTo(
                "/client/v4/accounts/test-account/ai/run/"
                    + "@cf/black-forest-labs/flux-1-schnell"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("cloudflare-image-base64.json"))));

    CloudflareWorkersAiProviderAdapter adapter = new CloudflareWorkersAiProviderAdapter(TRANSPORT);
    CredentialContext ctx = context("/client/v4/accounts/test-account/ai");
    assertThat(adapter.providerCode()).isEqualTo("cloudflare_workers_ai");
    assertThat(adapter.customEndpoint()).isFalse();
    assertThat(adapter.defaultBaseUrl())
        .contains(CloudflareWorkersAiProviderAdapter.ACCOUNT_PLACEHOLDER);
    assertThat(adapter.validate(ctx).status()).isEqualTo(ValidationStatus.VALID);
    assertThat(adapter.health(ctx).status()).isEqualTo(HealthStatus.HEALTHY);

    ModelDiscovery discovery = adapter.discoverModels(ctx);
    assertThat(discovery.source()).isEqualTo(DiscoverySource.REMOTE_API);
    assertThat(discovery.models())
        .extracting(DiscoveredModel::externalModelId)
        .containsExactly(
            "@cf/meta/llama-3.1-8b-instruct",
            "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
            "@cf/stabilityai/stable-diffusion-xl-base-1.0",
            "@cf/openai/whisper",
            "@cf/deepgram/aura-1-tts",
            "@cf/black-forest-labs/flux-1-schnell");
    // The live Model Search payload reports a universal UUID in `id` and the callable model name in
    // `name`; the UUID must never become the external model id sent to /run/<model>.
    assertThat(discovery.models())
        .extracting(DiscoveredModel::externalModelId)
        .allSatisfy(externalModelId -> assertThat(externalModelId).startsWith("@cf/"));
    assertThat(discovery.models().get(0).displayName()).isEqualTo("@cf/meta/llama-3.1-8b-instruct");
    assertThat(discovery.models().get(0).capabilities()).containsExactly(Capability.TEXT);
    assertThat(discovery.models().get(0).pricing()).containsKey("inputPer1k");
    assertThat(discovery.models().get(2).capabilities()).containsExactly(Capability.IMAGE);
    assertThat(discovery.models().get(3).capabilities()).containsExactly(Capability.TRANSCRIBE);
    assertThat(discovery.models().get(4).capabilities()).containsExactly(Capability.SPEECH);

    server.stubFor(
        post(urlPathEqualTo("/client/v4/accounts/test-account/ai/run/@cf/openai/whisper"))
            .withRequestBody(containing("\"audio\":"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"success\":true,\"result\":{\"text\":\"hello whisper\"}}")));
    server.stubFor(
        post(urlPathEqualTo("/client/v4/accounts/test-account/ai/run/@cf/deepgram/aura-1-tts"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "audio/mpeg")
                    .withBody(new byte[] {3, 4})));
    var transcription =
        adapter.transcribe(
            new com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider
                .TranscriptionRequest(
                ctx, "@cf/openai/whisper", new byte[] {1, 2}, "audio/wav", null, "r"));
    assertThat(transcription.transcript()).isEqualTo("hello whisper");
    var speech =
        adapter.generate(
            new com.yippilo.studio.application.provider.ai.SpeechGenerationProvider
                .SpeechGenerationRequest(ctx, "@cf/deepgram/aura-1-tts", "Hello", null, null, "r"));
    assertThat(speech.audioBytes()).containsExactly(3, 4);
    assertThat(speech.mimeType()).isEqualTo("audio/mpeg");

    TextGenerationProvider.TextGenerationResult text =
        adapter.generate(
            new TextGenerationProvider.TextGenerationRequest(
                ctx, "@cf/meta/llama-3.1-8b-instruct", "Be brief", "Say hello", 64, "req-1"));
    assertThat(text.text()).isEqualTo("Hello from Cloudflare Workers AI");
    assertThat(text.usage().inputTokens()).isEqualTo(14);
    assertThat(text.usage().outputTokens()).isEqualTo(5);

    ImageGenerationProvider.ImageGenerationResult png =
        adapter.generate(
            new ImageGenerationProvider.ImageGenerationRequest(
                ctx, "@cf/stabilityai/stable-diffusion-xl-base-1.0", "a cat", 512, 512, "req-2"));
    assertThat(new String(png.imageBytes(), StandardCharsets.UTF_8)).isEqualTo("PNGDATA");
    assertThat(png.mimeType()).isEqualTo("image/png");

    ImageGenerationProvider.ImageGenerationResult flux =
        adapter.generate(
            new ImageGenerationProvider.ImageGenerationRequest(
                ctx, "@cf/black-forest-labs/flux-1-schnell", "a dog", 0, 0, "req-3"));
    assertThat(new String(flux.imageBytes(), StandardCharsets.UTF_8)).isEqualTo("hello");
    assertThat(flux.mimeType()).isEqualTo("image/png");

    CredentialContext placeholder =
        new CredentialContext(
            URI.create("https://api.cloudflare.com/client/v4/accounts/YOUR_ACCOUNT_ID/ai"),
            "test-key-12345678",
            5);
    assertThat(adapter.validate(placeholder).status()).isEqualTo(ValidationStatus.INVALID);
    assertThat(adapter.validate(placeholder).detail()).contains("account id");
    assertThat(adapter.health(placeholder).status()).isEqualTo(HealthStatus.DOWN);
  }

  private static final String CF_ACCOUNT = "/client/v4/accounts/test-account/ai";
  private static final String CF_FLUX_PATH =
      CF_ACCOUNT + "/run/@cf/black-forest-labs/flux-1-schnell";

  private static CredentialContext cloudflareContext() {
    return context(CF_ACCOUNT);
  }

  private static ImageGenerationProvider.ImageGenerationRequest fluxRequest(CredentialContext ctx) {
    return new ImageGenerationProvider.ImageGenerationRequest(
        ctx, "@cf/black-forest-labs/flux-1-schnell", "a dog", 0, 0, "req-flux");
  }

  private static ResponseDefinitionBuilder capacityResponse() {
    return aResponse()
        .withStatus(429)
        .withHeader("Content-Type", "application/json")
        .withBody(
            "{\"success\":false,\"errors\":[{\"code\":3040,\"message\":\"Out of capacity,"
                + " please try again.\"}]}");
  }

  @Test
  void cloudflareCapacityRejectionsAreRetriedWithBackoffUntilTheImageIsReturned() {
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .inScenario("flux-capacity")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(capacityResponse())
            .willSetStateTo("capacity-1"));
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .inScenario("flux-capacity")
            .whenScenarioStateIs("capacity-1")
            .willReturn(capacityResponse())
            .willSetStateTo("capacity-2"));
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .inScenario("flux-capacity")
            .whenScenarioStateIs("capacity-2")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("cloudflare-image-base64.json"))));

    CloudflareWorkersAiProviderAdapter adapter =
        new CloudflareWorkersAiProviderAdapter(
            TRANSPORT,
            new CloudflareWorkersAiThrottle(0, 0, Duration.ZERO, 2, Duration.ofMillis(1)));

    ImageGenerationProvider.ImageGenerationResult image =
        adapter.generate(fluxRequest(cloudflareContext()));

    assertThat(new String(image.imageBytes(), StandardCharsets.UTF_8)).isEqualTo("hello");
    server.verify(3, postRequestedFor(urlPathEqualTo(CF_FLUX_PATH)));
  }

  @Test
  void cloudflareImageGenerationsArePacedPerAccount() {
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("cloudflare-image-base64.json"))));

    CloudflareWorkersAiProviderAdapter adapter =
        new CloudflareWorkersAiProviderAdapter(
            TRANSPORT,
            new CloudflareWorkersAiThrottle(0, 0, Duration.ofMillis(150), 0, Duration.ZERO));
    CredentialContext ctx = cloudflareContext();

    adapter.generate(fluxRequest(ctx));
    long started = System.nanoTime();
    adapter.generate(fluxRequest(ctx));
    long elapsedMillis = (System.nanoTime() - started) / 1_000_000L;

    assertThat(elapsedMillis).isGreaterThanOrEqualTo(100L);
    server.verify(2, postRequestedFor(urlPathEqualTo(CF_FLUX_PATH)));
  }

  @Test
  void cloudflareImageRequestOmitsFrameSizeForModelsThatDoNotDeclareIt() {
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "image/png")
                    .withBody(png(16, 16))));

    CloudflareWorkersAiProviderAdapter adapter = new CloudflareWorkersAiProviderAdapter(TRANSPORT);
    ImageGenerationProvider.ImageGenerationResult image =
        adapter.generate(
            new ImageGenerationProvider.ImageGenerationRequest(
                cloudflareContext(),
                "@cf/black-forest-labs/flux-1-schnell",
                "a dog",
                768,
                1344,
                "req-flux-size"));

    // flux-1-schnell declares only prompt and steps with additionalProperties: false, so sending a
    // frame size makes Cloudflare answer 5006 "Additional or unevaluated properties".
    assertThat(server.getAllServeEvents().get(0).getRequest().getBodyAsString())
        .contains("\"prompt\":\"a dog\"")
        .doesNotContain("width")
        .doesNotContain("height");
    // The square frame the model actually returned is recorded, not the requested 9:16 size.
    assertThat(image.width()).isEqualTo(16);
    assertThat(image.height()).isEqualTo(16);
  }

  @Test
  void cloudflareImageFrameSizeIsSentClampedToModelsThatDeclareIt() {
    String phoenixPath = CF_ACCOUNT + "/run/@cf/leonardo/phoenix-1.0";
    server.stubFor(
        post(urlPathEqualTo(phoenixPath))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "image/png")
                    .withBody(png(8, 12))));

    CloudflareWorkersAiProviderAdapter adapter = new CloudflareWorkersAiProviderAdapter(TRANSPORT);
    ImageGenerationProvider.ImageGenerationResult vertical =
        adapter.generate(
            new ImageGenerationProvider.ImageGenerationRequest(
                cloudflareContext(),
                "@cf/leonardo/phoenix-1.0",
                "a cat",
                768,
                1344,
                "req-phoenix-vertical"));
    adapter.generate(
        new ImageGenerationProvider.ImageGenerationRequest(
            cloudflareContext(),
            "@cf/leonardo/phoenix-1.0",
            "a cat",
            4096,
            4096,
            "req-phoenix-huge"));

    List<ServeEvent> events = server.getAllServeEvents();
    assertThat(events).hasSize(2);
    // phoenix-1.0 declares width/height up to 2048 per side, so the vertical frame is passed
    // through.
    assertThat(events.get(1).getRequest().getBodyAsString())
        .contains("\"width\":768")
        .contains("\"height\":1344");
    // Larger requests are clamped to the documented maximum instead of being rejected.
    assertThat(events.get(0).getRequest().getBodyAsString())
        .contains("\"width\":2048")
        .contains("\"height\":2048");
    assertThat(vertical.width()).isEqualTo(8);
    assertThat(vertical.height()).isEqualTo(12);
  }

  @Test
  void cloudflareWhisperWordTimestampsBecomeWordTimings() {
    server.stubFor(
        post(urlPathEqualTo(CF_ACCOUNT + "/run/@cf/openai/whisper"))
            .withRequestBody(containing("\"audio\":[1,2]"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"success\":true,\"result\":{\"text\":\"hello whisper world\","
                            + "\"word_count\":3,\"words\":["
                            + "{\"word\":\"hello\",\"start\":0.0,\"end\":0.4},"
                            + "{\"word\":\"whisper\",\"start\":0.4,\"end\":1.05},"
                            + "{\"word\":\"world\",\"start\":1.05,\"end\":1.6}]}}")));

    CloudflareWorkersAiProviderAdapter adapter = new CloudflareWorkersAiProviderAdapter(TRANSPORT);
    var transcription =
        adapter.transcribe(
            new SpeechRecognitionProvider.TranscriptionRequest(
                cloudflareContext(),
                "@cf/openai/whisper",
                new byte[] {1, 2},
                "audio/mpeg",
                "en",
                "req-whisper-words"));

    assertThat(transcription.transcript()).isEqualTo("hello whisper world");
    // The audio goes out as an array of unsigned byte values, which is what the Workers AI
    // speech-recognition input schema declares (a base64 string is rejected with error 5006).
    server.verify(1, postRequestedFor(urlPathEqualTo(CF_ACCOUNT + "/run/@cf/openai/whisper")));
    assertThat(transcription.words())
        .extracting(SpeechRecognitionProvider.WordTiming::word)
        .containsExactly("hello", "whisper", "world");
    // Whisper reports seconds; WordTiming carries milliseconds.
    assertThat(transcription.words().get(0).startMs()).isZero();
    assertThat(transcription.words().get(0).endMs()).isEqualTo(400);
    assertThat(transcription.words().get(1).startMs()).isEqualTo(400);
    assertThat(transcription.words().get(1).endMs()).isEqualTo(1050);
    assertThat(transcription.words().get(2).startMs()).isEqualTo(1050);
    assertThat(transcription.words().get(2).endMs()).isEqualTo(1600);

    // A model that reports words without timestamps (the real-time flux model carries only a
    // confidence) yields no timings, so the renderer falls back to estimated caption timing
    // instead of mistaking the words for timed ones.
    server.stubFor(
        post(urlPathEqualTo(CF_ACCOUNT + "/run/@cf/deepgram/flux"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"success\":true,\"result\":{\"text\":\"hello flux\","
                            + "\"words\":[{\"word\":\"hello\",\"confidence\":0.9},"
                            + "{\"word\":\"flux\",\"confidence\":0.8}]}}")));
    var untimed =
        adapter.transcribe(
            new SpeechRecognitionProvider.TranscriptionRequest(
                cloudflareContext(),
                "@cf/deepgram/flux",
                new byte[] {1, 2},
                "audio/mpeg",
                "en",
                "req-flux-words"));
    assertThat(untimed.transcript()).isEqualTo("hello flux");
    assertThat(untimed.words()).isEmpty();
  }

  @Test
  void cloudflareErrorsAreClassifiedByProviderErrorCode() {
    CloudflareWorkersAiProviderAdapter adapter = new CloudflareWorkersAiProviderAdapter(TRANSPORT);
    CredentialContext ctx = cloudflareContext();

    // 3040 out of capacity: retryable rate limit carrying the provider's Retry-After.
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .willReturn(capacityResponse().withHeader("Retry-After", "4")));
    assertThatThrownBy(() -> adapter.generate(fluxRequest(ctx)))
        .isInstanceOfSatisfying(
            ProviderCallException.class,
            failure -> {
              assertThat(failure.failureType()).isEqualTo(ProviderFailureType.RATE_LIMITED);
              assertThat(failure.retryable()).isTrue();
              assertThat(failure.retryAfter()).isEqualTo(Duration.ofSeconds(4));
              assertThat(failure.getMessage()).containsIgnoringCase("out of capacity");
            });

    // 3036 daily free allocation exhausted: surfaced as a rate limit that must not be retried.
    server.resetAll();
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .willReturn(
                aResponse()
                    .withStatus(429)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"success\":false,\"errors\":[{\"code\":3036,\"message\":\"You have used"
                            + " up your daily free allocation of 10,000 neurons.\"}]}")));
    assertThatThrownBy(() -> adapter.generate(fluxRequest(ctx)))
        .isInstanceOfSatisfying(
            ProviderCallException.class,
            failure -> {
              assertThat(failure.failureType()).isEqualTo(ProviderFailureType.RATE_LIMITED);
              assertThat(failure.retryable()).isFalse();
              assertThat(failure.getMessage()).contains("10,000 neurons");
            });

    // 4006 is how Cloudflare's image models report the same daily allocation: HTTP 400, but a
    // quota rejection rather than an invalid request.
    server.resetAll();
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .willReturn(
                aResponse()
                    .withStatus(400)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"success\":false,\"errors\":[{\"code\":4006,\"message\":\"you have used up"
                            + " your daily free allocation of 10,000 neurons, please upgrade to"
                            + " Cloudflare's Workers Paid plan if you would like to continue\"}]}")));
    assertThatThrownBy(() -> adapter.generate(fluxRequest(ctx)))
        .isInstanceOfSatisfying(
            ProviderCallException.class,
            failure -> {
              assertThat(failure.failureType()).isEqualTo(ProviderFailureType.RATE_LIMITED);
              assertThat(failure.retryable()).isFalse();
              assertThat(failure.getMessage()).contains("10,000 neurons");
            });

    // 3007 request timeout arrives as HTTP 408 and must be retryable instead of invalid.
    server.resetAll();
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .willReturn(
                aResponse()
                    .withStatus(408)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"success\":false,\"errors\":[{\"code\":3007,\"message\":\"Request"
                            + " timeout\"}]}")));
    assertThatThrownBy(() -> adapter.generate(fluxRequest(ctx)))
        .isInstanceOfSatisfying(
            ProviderCallException.class,
            failure -> {
              assertThat(failure.failureType()).isEqualTo(ProviderFailureType.TIMEOUT);
              assertThat(failure.retryable()).isTrue();
            });

    // 5035 model requires the Workers Paid plan: configuration problem, not a bad request.
    server.resetAll();
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .willReturn(
                aResponse()
                    .withStatus(403)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"success\":false,\"errors\":[{\"code\":5035,\"message\":\"This model"
                            + " requires a Workers Paid plan.\"}]}")));
    assertThatThrownBy(() -> adapter.generate(fluxRequest(ctx)))
        .isInstanceOfSatisfying(
            ProviderCallException.class,
            failure -> {
              assertThat(failure.failureType()).isEqualTo(ProviderFailureType.CONFIGURATION);
              assertThat(failure.retryable()).isFalse();
            });

    // 8007 prompt safety filter: a content-filter rejection (not a retryable failure), with the
    // provider's duplicated "AiError:" prefix stripped from the detail.
    server.resetAll();
    server.stubFor(
        post(urlPathEqualTo(CF_FLUX_PATH))
            .willReturn(
                aResponse()
                    .withStatus(400)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"success\":false,\"errors\":[{\"code\":8007,\"message\":\"AiError:"
                            + " AiError: Input prompt contains NSFW content.\"}]}")));
    assertThatThrownBy(() -> adapter.generate(fluxRequest(ctx)))
        .isInstanceOfSatisfying(
            ProviderCallException.class,
            failure -> {
              assertThat(failure.failureType()).isEqualTo(ProviderFailureType.CONTENT_FILTERED);
              assertThat(failure.retryable()).isFalse();
              assertThat(failure.getMessage())
                  .contains("prompt filter")
                  .contains("8007")
                  .contains("Input prompt contains NSFW content.")
                  .doesNotContain("AiError");
            });
  }

  @Test
  void elevenLabsValidationFallsBackToModelsForScopedKeys() {
    server.stubFor(
        get(urlPathEqualTo("/el/v1/user"))
            .withHeader("xi-api-key", equalTo("test-key-12345678"))
            .willReturn(
                aResponse()
                    .withStatus(401)
                    .withBody("{\"detail\":{\"status\":\"missing_permissions\"}}")));
    server.stubFor(
        get(urlPathEqualTo("/el/v1/models"))
            .withHeader("xi-api-key", equalTo("test-key-12345678"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(fixture("elevenlabs-models.json"))));

    ElevenLabsProviderAdapter adapter = new ElevenLabsProviderAdapter(TRANSPORT);
    CredentialContext ctx = context("/el/v1");
    var scoped = adapter.validate(ctx);
    assertThat(scoped.status()).isEqualTo(ValidationStatus.VALID);
    assertThat(scoped.detail()).contains("models endpoint").contains("user_read");
    assertThat(adapter.health(ctx).status()).isEqualTo(HealthStatus.HEALTHY);

    server.resetAll();
    server.stubFor(get(urlPathEqualTo("/el/v1/user")).willReturn(aResponse().withStatus(401)));
    server.stubFor(get(urlPathEqualTo("/el/v1/models")).willReturn(aResponse().withStatus(401)));
    var rejected = adapter.validate(ctx);
    assertThat(rejected.status()).isEqualTo(ValidationStatus.INVALID);
    assertThat(rejected.detail()).contains("/user").contains("/models").contains("scopes");
    assertThat(adapter.health(ctx).status()).isEqualTo(HealthStatus.DOWN);
  }
}
