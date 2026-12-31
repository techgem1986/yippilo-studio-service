package com.yippilo.studio.adapters.provider;

import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.model;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.requireSuccess;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.resolve;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.timeout;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.CredentialValidationResult;
import com.yippilo.studio.application.provider.ai.DiscoveredModel;
import com.yippilo.studio.application.provider.ai.HealthCheckResult;
import com.yippilo.studio.application.provider.ai.ModelDiscovery;
import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.ai.SpeechGenerationProvider;
import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider;
import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.WordTiming;
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Deepgram adapter for transcription (FR-MEDIA-007) and speech synthesis (FR-MEDIA-005). */
@Component
public class DeepgramProviderAdapter
    implements ProviderAdapter, SpeechRecognitionProvider, SpeechGenerationProvider {

  private final ProviderHttpTransport transport;

  public DeepgramProviderAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "deepgram";
  }

  @Override
  public String displayName() {
    return "Deepgram";
  }

  @Override
  public String vendor() {
    return "Deepgram";
  }

  @Override
  public String defaultBaseUrl() {
    return "https://api.deepgram.com/v1";
  }

  @Override
  public boolean customEndpoint() {
    return false;
  }

  @Override
  public Set<Capability> supportedCapabilities() {
    return Set.of(Capability.TRANSCRIBE, Capability.SPEECH);
  }

  @Override
  public List<DiscoveredModel> staticCatalogModels() {
    return List.of(
        model(
            "nova-3",
            "Nova 3",
            Capability.TRANSCRIBE,
            CapabilitiesSource.STATIC_CATALOG,
            Map.of(
                "perMinute", 0.0059,
                "currency", "USD",
                "note", "static catalog snapshot; verify current pricing"),
            null),
        model(
            "aura-asteria-en",
            "Aura Asteria (English)",
            Capability.SPEECH,
            CapabilitiesSource.STATIC_CATALOG,
            Map.of(
                "per1kChars", 0.03,
                "currency", "USD",
                "note", "static catalog snapshot; verify current pricing"),
            null));
  }

  private static Map<String, String> authHeaders(String apiKey, String accept) {
    return Map.of("Accept", accept, "Authorization", "Token " + apiKey);
  }

  @Override
  public CredentialValidationResult validate(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/projects"),
            authHeaders(context.apiKey(), "application/json"),
            timeout(context));
    if (response.success()) {
      return CredentialValidationResult.valid("Projects endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return CredentialValidationResult.invalid(
          "Deepgram rejected the credential (HTTP " + response.status() + ").");
    }
    if (response.status() == 429 || response.status() >= 500) {
      requireSuccess(response, "credential validation");
    }
    return CredentialValidationResult.invalid(
        "Deepgram returned HTTP " + response.status() + " during validation.");
  }

  @Override
  public ModelDiscovery discoverModels(CredentialContext context) {
    try {
      ProviderHttpTransport.Response response =
          transport.get(
              resolve(context, "/models"),
              authHeaders(context.apiKey(), "application/json"),
              timeout(context));
      requireSuccess(response, "model discovery");
      JsonNode root = ProviderJson.parse(response.text());
      List<DiscoveredModel> models = new ArrayList<>();
      collectModels(ProviderJson.node(root, "stt"), Capability.TRANSCRIBE, models);
      collectModels(ProviderJson.node(root, "tts"), Capability.SPEECH, models);
      return models.isEmpty()
          ? ModelDiscovery.staticCatalog(staticCatalogModels())
          : ModelDiscovery.remote(models);
    } catch (ProviderCallException exception) {
      return ModelDiscovery.staticCatalog(staticCatalogModels());
    }
  }

  private void collectModels(JsonNode array, Capability capability, List<DiscoveredModel> out) {
    if (array == null || !array.isArray()) {
      return;
    }
    for (int index = 0; index < array.size(); index++) {
      JsonNode item = array.get(index);
      String canonical = ProviderJson.text(item, "canonical_name");
      String name = ProviderJson.text(item, "name");
      String id = canonical != null && !canonical.isBlank() ? canonical : name;
      if (id == null || id.isBlank()) {
        continue;
      }
      Optional<DiscoveredModel> catalog =
          staticCatalogModels().stream()
              .filter(entry -> entry.externalModelId().equals(id))
              .findFirst();
      if (catalog.isPresent()) {
        DiscoveredModel entry = catalog.get();
        out.add(
            new DiscoveredModel(
                entry.externalModelId(),
                entry.displayName(),
                entry.modelType(),
                entry.capabilities(),
                CapabilitiesSource.STATIC_CATALOG,
                entry.pricing(),
                null));
      } else {
        out.add(
            model(
                id,
                ProviderJson.text(item, "name"),
                capability,
                CapabilitiesSource.DISCOVERED,
                Map.of(),
                null));
      }
    }
  }

  @Override
  public HealthCheckResult health(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/projects"),
            authHeaders(context.apiKey(), "application/json"),
            timeout(context));
    int latency = (int) response.latencyMs();
    if (response.success()) {
      return HealthCheckResult.of(HealthStatus.HEALTHY, latency, "Projects endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return HealthCheckResult.of(
          HealthStatus.DOWN,
          latency,
          "Deepgram rejected the credential (HTTP " + response.status() + ").");
    }
    return HealthCheckResult.of(
        response.status() >= 500 ? HealthStatus.DOWN : HealthStatus.DEGRADED,
        latency,
        "Deepgram returned HTTP " + response.status() + ".");
  }

  @Override
  public TranscriptionResult transcribe(TranscriptionRequest request) {
    CredentialContext context = request.context();
    String mimeType =
        request.mimeType() == null || request.mimeType().isBlank()
            ? "audio/wav"
            : request.mimeType();
    String path =
        "/listen?model="
            + ProviderJson.urlEncode(request.externalModelId())
            + (request.language() == null || request.language().isBlank()
                ? ""
                : "&language=" + ProviderJson.urlEncode(request.language()));
    ProviderHttpTransport.Response response =
        transport.postBytes(
            resolve(context, path),
            Map.of("Accept", "application/json", "Authorization", "Token " + context.apiKey()),
            request.audioBytes(),
            mimeType,
            timeout(context));
    requireSuccess(response, "transcription");
    JsonNode root = ProviderJson.parse(response.text());
    JsonNode results = ProviderJson.node(root, "results");
    JsonNode channel = ProviderJson.first(ProviderJson.node(results, "channels"));
    JsonNode alternative = ProviderJson.first(ProviderJson.node(channel, "alternatives"));
    String transcript = alternative == null ? null : ProviderJson.text(alternative, "transcript");
    if (transcript == null) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Deepgram returned no transcript.");
    }
    String language = channel == null ? null : ProviderJson.text(channel, "detected_language");
    String requestId = ProviderJson.text(ProviderJson.node(root, "metadata"), "request_id");
    return new TranscriptionResult(
        transcript,
        language,
        List.of(),
        TokenUsage.none(),
        requestId,
        response.latencyMs(),
        words(alternative));
  }

  /**
   * Maps the provider's word timestamps ({@code words[].start}/{@code end} in seconds) onto the
   * capability's {@code WordTiming} list, preferring the punctuated spelling. Missing or malformed
   * entries are skipped so a transcript without timings still yields a usable result.
   */
  private static List<WordTiming> words(JsonNode alternative) {
    JsonNode nodes = alternative == null ? null : ProviderJson.node(alternative, "words");
    if (nodes == null || !nodes.isArray()) {
      return List.of();
    }
    List<WordTiming> words = new ArrayList<>();
    for (int index = 0; index < nodes.size(); index++) {
      JsonNode node = nodes.get(index);
      String word = ProviderJson.text(node, "punctuated_word");
      if (word == null || word.isBlank()) {
        word = ProviderJson.text(node, "word");
      }
      Double start = ProviderJson.number(node, "start");
      Double end = ProviderJson.number(node, "end");
      if (word == null || word.isBlank() || start == null) {
        continue;
      }
      int startMs = (int) Math.round(start * 1000.0);
      int endMs = end == null ? startMs : (int) Math.round(end * 1000.0);
      words.add(new WordTiming(word, startMs, Math.max(startMs, endMs)));
    }
    return words;
  }

  @Override
  public SpeechGenerationResult generate(SpeechGenerationRequest request) {
    CredentialContext context = request.context();
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/speak?model=" + ProviderJson.urlEncode(request.externalModelId())),
            authHeaders(context.apiKey(), "audio/mpeg"),
            ProviderJson.write(Map.of("text", request.text())),
            timeout(context));
    requireSuccess(response, "speech generation");
    String contentType = response.contentType() == null ? "" : response.contentType();
    String mimeType =
        contentType.contains(";")
            ? contentType.substring(0, contentType.indexOf(';')).trim()
            : contentType;
    return new SpeechGenerationResult(
        response.body(),
        mimeType.isBlank() ? "audio/mpeg" : mimeType,
        TokenUsage.none(),
        null,
        response.latencyMs());
  }
}
