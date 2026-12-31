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
import com.yippilo.studio.application.provider.ai.MusicGenerationProvider;
import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.ai.SpeechGenerationProvider;
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** ElevenLabs adapter for voice generation (FR-MEDIA-005) and background music (FR-MEDIA-006). */
@Component
public class ElevenLabsProviderAdapter
    implements ProviderAdapter, SpeechGenerationProvider, MusicGenerationProvider {

  private final ProviderHttpTransport transport;

  public ElevenLabsProviderAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "elevenlabs";
  }

  @Override
  public String displayName() {
    return "ElevenLabs";
  }

  @Override
  public String vendor() {
    return "ElevenLabs";
  }

  @Override
  public String defaultBaseUrl() {
    return "https://api.elevenlabs.io/v1";
  }

  @Override
  public boolean customEndpoint() {
    return false;
  }

  @Override
  public Set<Capability> supportedCapabilities() {
    return Set.of(Capability.SPEECH, Capability.MUSIC);
  }

  @Override
  public List<DiscoveredModel> staticCatalogModels() {
    return List.of(
        model(
            "eleven_multilingual_v2",
            "Eleven Multilingual v2",
            Capability.SPEECH,
            CapabilitiesSource.STATIC_CATALOG,
            Map.of(
                "per1kChars", 0.15,
                "currency", "USD",
                "note", "static catalog snapshot; verify current pricing"),
            null),
        model(
            "music_v1",
            "Eleven Music v1",
            Capability.MUSIC,
            CapabilitiesSource.STATIC_CATALOG,
            Map.of(
                "perMinute", 0.08,
                "currency", "USD",
                "note", "static catalog snapshot; verify current pricing"),
            null));
  }

  private static Map<String, String> authHeaders(String apiKey, String accept) {
    return Map.of("Accept", accept, "xi-api-key", apiKey);
  }

  @Override
  public CredentialValidationResult validate(CredentialContext context) {
    ProviderHttpTransport.Response userResponse =
        transport.get(
            resolve(context, "/user"),
            authHeaders(context.apiKey(), "application/json"),
            timeout(context));
    if (userResponse.success()) {
      return CredentialValidationResult.valid("ElevenLabs user endpoint reachable.");
    }
    if (userResponse.status() == 429 || userResponse.status() >= 500) {
      requireSuccess(userResponse, "credential validation");
    }
    // Scoped ElevenLabs API keys may lack the user_read scope (or the account may not expose
    // /user); /models is an independent read-only check that still proves the key is accepted.
    ProviderHttpTransport.Response modelsResponse =
        transport.get(
            resolve(context, "/models"),
            authHeaders(context.apiKey(), "application/json"),
            timeout(context));
    if (modelsResponse.success()) {
      return CredentialValidationResult.valid(
          "ElevenLabs models endpoint reachable (key accepted; /user returned HTTP "
              + userResponse.status()
              + " — grant the user_read scope for profile/balance data).");
    }
    if (modelsResponse.status() == 429 || modelsResponse.status() >= 500) {
      requireSuccess(modelsResponse, "credential validation");
    }
    if (userResponse.status() == 401
        || userResponse.status() == 403
        || modelsResponse.status() == 401
        || modelsResponse.status() == 403) {
      return CredentialValidationResult.invalid(
          "ElevenLabs rejected the credential (HTTP "
              + userResponse.status()
              + " on /user, HTTP "
              + modelsResponse.status()
              + " on /models). Check the key and its scopes (user_read / models_read).");
    }
    return CredentialValidationResult.invalid(
        "ElevenLabs returned HTTP "
            + userResponse.status()
            + " on /user and HTTP "
            + modelsResponse.status()
            + " on /models during validation.");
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
      if (root.isArray()) {
        for (int index = 0; index < root.size(); index++) {
          JsonNode item = root.get(index);
          String modelId = ProviderJson.text(item, "model_id");
          if (modelId == null || modelId.isBlank()) {
            continue;
          }
          Capability capability;
          if (modelId.toLowerCase(java.util.Locale.ROOT).contains("music")) {
            capability = Capability.MUSIC;
          } else if ("true".equalsIgnoreCase(ProviderJson.text(item, "can_do_text_to_speech"))) {
            capability = Capability.SPEECH;
          } else {
            continue; // unknown modality: never claim a capability the model may not have
          }
          DiscoveredModel entry =
              catalogEntry(modelId, capability, ProviderJson.text(item, "name"));
          models.add(entry);
        }
      }
      // ElevenLabs' /v1/models listing never reports the Music models (they are only reachable
      // through POST /v1/music with an explicit model_id), so the static music entries are merged
      // in — otherwise MUSIC_GENERATION could never be routed.
      for (DiscoveredModel entry : staticCatalogModels()) {
        if (entry.modelType() == Capability.MUSIC
            && models.stream()
                .noneMatch(
                    candidate -> candidate.externalModelId().equals(entry.externalModelId()))) {
          models.add(entry);
        }
      }
      return models.isEmpty()
          ? ModelDiscovery.staticCatalog(staticCatalogModels())
          : ModelDiscovery.remote(models);
    } catch (ProviderCallException exception) {
      return ModelDiscovery.staticCatalog(staticCatalogModels());
    }
  }

  private DiscoveredModel catalogEntry(String modelId, Capability capability, String name) {
    return staticCatalogModels().stream()
        .filter(entry -> entry.externalModelId().equals(modelId))
        .findFirst()
        .orElseGet(() ->
            model(
                modelId,
                name == null || name.isBlank() ? modelId : name,
                capability,
                CapabilitiesSource.DISCOVERED,
                Map.of(),
                null));
  }

  @Override
  public HealthCheckResult health(CredentialContext context) {
    ProviderHttpTransport.Response userResponse =
        transport.get(
            resolve(context, "/user"),
            authHeaders(context.apiKey(), "application/json"),
            timeout(context));
    if (userResponse.success()) {
      return HealthCheckResult.of(
          HealthStatus.HEALTHY, (int) userResponse.latencyMs(), "User endpoint reachable.");
    }
    if (userResponse.status() == 429 || userResponse.status() >= 500) {
      return HealthCheckResult.of(
          userResponse.status() >= 500 ? HealthStatus.DOWN : HealthStatus.DEGRADED,
          (int) userResponse.latencyMs(),
          "ElevenLabs returned HTTP " + userResponse.status() + ".");
    }
    ProviderHttpTransport.Response modelsResponse =
        transport.get(
            resolve(context, "/models"),
            authHeaders(context.apiKey(), "application/json"),
            timeout(context));
    int latency = (int) modelsResponse.latencyMs();
    if (modelsResponse.success()) {
      return HealthCheckResult.of(
          HealthStatus.HEALTHY,
          latency,
          "Models endpoint reachable (user profile needs the user_read scope).");
    }
    if (userResponse.status() == 401
        || userResponse.status() == 403
        || modelsResponse.status() == 401
        || modelsResponse.status() == 403) {
      return HealthCheckResult.of(
          HealthStatus.DOWN,
          latency,
          "ElevenLabs rejected the credential (HTTP "
              + userResponse.status()
              + " on /user, HTTP "
              + modelsResponse.status()
              + " on /models).");
    }
    return HealthCheckResult.of(
        HealthStatus.DEGRADED,
        latency,
        "ElevenLabs returned HTTP "
            + userResponse.status()
            + " on /user and HTTP "
            + modelsResponse.status()
            + " on /models.");
  }

  @Override
  public Optional<HealthCheckResult.ProviderBalance> fetchBalance(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/user/subscription"),
            authHeaders(context.apiKey(), "application/json"),
            timeout(context));
    if (!response.success()) {
      return Optional.empty();
    }
    JsonNode root = ProviderJson.parse(response.text());
    Long used = ProviderJson.longValue(root, "character_count");
    Long limit = ProviderJson.longValue(root, "character_limit");
    if (used == null || limit == null) {
      return Optional.empty();
    }
    BigDecimal remaining = BigDecimal.valueOf(Math.max(0L, limit - used));
    return Optional.of(
        new HealthCheckResult.ProviderBalance(
            remaining, "characters", null, "ElevenLabs character quota"));
  }

  @Override
  public SpeechGenerationResult generate(SpeechGenerationRequest request) {
    CredentialContext context = request.context();
    String voice =
        request.voice() == null || request.voice().isBlank()
            ? resolveDefaultVoice(context)
            : request.voice().trim();
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("text", request.text());
    payload.put("model_id", request.externalModelId());
    if (request.languageCode() != null
        && !request.languageCode().isBlank()
        && supportsLanguageCode(request.externalModelId())) {
      payload.put("language_code", request.languageCode().trim());
    }
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/text-to-speech/" + ProviderJson.urlEncode(voice)),
            authHeaders(context.apiKey(), "audio/mpeg"),
            ProviderJson.write(payload),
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

  /**
   * ElevenLabs accepts {@code language_code} only on its multilingual-capable models; older or
   * English-only models detect the language from the text, so the parameter is left out there
   * instead of failing the request.
   */
  private static boolean supportsLanguageCode(String modelId) {
    if (modelId == null) {
      return false;
    }
    String model = modelId.trim().toLowerCase(java.util.Locale.ROOT);
    return model.equals("eleven_multilingual_v2")
        || model.equals("eleven_flash_v2_5")
        || model.equals("eleven_turbo_v2_5")
        || model.startsWith("eleven_v3");
  }

  /**
   * ElevenLabs expects a voice id in the {@code /text-to-speech/{voice_id}} path — a model id there
   * is rejected. When the caller does not pin a voice, the account's first voice is used.
   */
  private String resolveDefaultVoice(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/voices"),
            authHeaders(context.apiKey(), "application/json"),
            timeout(context));
    requireSuccess(response, "voice lookup");
    JsonNode root = ProviderJson.parse(response.text());
    JsonNode voices = ProviderJson.node(root, "voices");
    if (voices != null && voices.isArray()) {
      for (JsonNode voice : voices) {
        String voiceId = ProviderJson.text(voice, "voice_id");
        if (voiceId != null && !voiceId.isBlank()) {
          return voiceId;
        }
      }
    }
    throw new ProviderCallException(
        ProviderFailureType.CONFIGURATION,
        "No ElevenLabs voice is available; add a voice to the account or pass an explicit voice id.");
  }

  @Override
  public MusicGenerationResult generate(MusicGenerationRequest request) {
    CredentialContext context = request.context();
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("prompt", request.prompt());
    // ElevenLabs accepts 3000–600000 ms; shorter requests are clamped up rather than rejected.
    payload.put(
        "music_length_ms",
        Math.min(600_000, Math.max(3_000, Math.max(1, request.durationSeconds()) * 1000)));
    payload.put("model_id", request.externalModelId());
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/music"),
            authHeaders(context.apiKey(), "audio/mpeg"),
            ProviderJson.write(payload),
            timeout(context));
    requireSuccess(response, "music generation");
    String contentType = response.contentType() == null ? "" : response.contentType();
    String mimeType =
        contentType.contains(";")
            ? contentType.substring(0, contentType.indexOf(';')).trim()
            : contentType;
    return new MusicGenerationResult(
        response.body(),
        mimeType.isBlank() ? "audio/mpeg" : mimeType,
        request.durationSeconds(),
        TokenUsage.none(),
        null,
        response.latencyMs());
  }
}
