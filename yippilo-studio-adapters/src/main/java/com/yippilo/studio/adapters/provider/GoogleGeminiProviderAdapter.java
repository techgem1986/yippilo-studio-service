package com.yippilo.studio.adapters.provider;

import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.capabilityForName;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.model;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.requireSuccess;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.resolve;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.timeout;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.CredentialValidationResult;
import com.yippilo.studio.application.provider.ai.DiscoveredModel;
import com.yippilo.studio.application.provider.ai.HealthCheckResult;
import com.yippilo.studio.application.provider.ai.ImageGenerationProvider;
import com.yippilo.studio.application.provider.ai.ModelDiscovery;
import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.ai.TextGenerationProvider;
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.application.provider.ai.VideoGenerationProvider;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Google Gemini adapter (SRS §4.2 initial provider matrix). Implements TEXT via {@code
 * :generateContent}, IMAGE via {@code :predict} (imagen-style instances) and a best-effort
 * synchronous VIDEO {@code :predict} snapshot that Phase 5's media pipeline will build on.
 */
@Component
public class GoogleGeminiProviderAdapter
    implements ProviderAdapter,
        TextGenerationProvider,
        ImageGenerationProvider,
        VideoGenerationProvider {

  private final ProviderHttpTransport transport;

  public GoogleGeminiProviderAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "google_gemini";
  }

  @Override
  public String displayName() {
    return "Google Gemini";
  }

  @Override
  public String vendor() {
    return "Google";
  }

  @Override
  public String defaultBaseUrl() {
    return "https://generativelanguage.googleapis.com";
  }

  @Override
  public boolean customEndpoint() {
    return false;
  }

  @Override
  public Set<Capability> supportedCapabilities() {
    return Set.of(Capability.TEXT, Capability.IMAGE, Capability.VIDEO);
  }

  @Override
  public List<DiscoveredModel> staticCatalogModels() {
    Map<String, Object> flashPricing =
        Map.of(
            "inputPer1k",
            0.0003,
            "outputPer1k",
            0.0025,
            "currency",
            "USD",
            "note",
            "static catalog snapshot; verify current pricing");
    return List.of(
        model(
            "gemini-2.5-flash",
            "Gemini 2.5 Flash",
            Capability.TEXT,
            CapabilitiesSource.STATIC_CATALOG,
            flashPricing,
            null),
        model(
            "gemini-2.5-pro",
            "Gemini 2.5 Pro",
            Capability.TEXT,
            CapabilitiesSource.STATIC_CATALOG,
            Map.of(
                "inputPer1k",
                0.00125,
                "outputPer1k",
                0.01,
                "currency",
                "USD",
                "note",
                "static catalog snapshot; verify current pricing"),
            null),
        model(
            "imagen-4.0-generate-001",
            "Imagen 4",
            Capability.IMAGE,
            CapabilitiesSource.STATIC_CATALOG,
            Map.of(
                "perImage", 0.04,
                "currency", "USD",
                "note", "static catalog snapshot; verify current pricing"),
            null),
        model(
            "veo-3.0-generate-preview",
            "Veo 3",
            Capability.VIDEO,
            CapabilitiesSource.STATIC_CATALOG,
            Map.of(
                "perSecond", 0.4,
                "currency", "USD",
                "note", "static catalog snapshot; verify current pricing"),
            null));
  }

  /**
   * Snapshot pricing for a Gemini text model when Google's model listing (which carries no prices)
   * does not match a static catalog entry. Family-based approximations are labelled as such; an
   * unknown family yields an empty map so the estimate stays explicitly unknown (never invented).
   */
  private static Map<String, Object> discoveredPricing(String externalId) {
    String id = externalId == null ? "" : externalId.toLowerCase(java.util.Locale.ROOT);
    String note =
        "approximate Gemini pricing snapshot 2026-12 for "
            + externalId
            + "; verify current pricing";
    if (id.contains("flash-lite")) {
      return Map.of("inputPer1k", 0.0001, "outputPer1k", 0.0004, "currency", "USD", "note", note);
    }
    if (id.contains("flash")) {
      return Map.of("inputPer1k", 0.0003, "outputPer1k", 0.0025, "currency", "USD", "note", note);
    }
    if (id.contains("pro")) {
      return Map.of("inputPer1k", 0.00125, "outputPer1k", 0.01, "currency", "USD", "note", note);
    }
    return Map.of();
  }

  private static Map<String, String> apiKeyHeaders(String apiKey) {
    return Map.of("Accept", "application/json", "x-goog-api-key", apiKey);
  }

  @Override
  public CredentialValidationResult validate(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/v1beta/models"), apiKeyHeaders(context.apiKey()), timeout(context));
    if (response.success()) {
      return CredentialValidationResult.valid("Models endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return CredentialValidationResult.invalid(
          "Gemini rejected the credential (HTTP " + response.status() + ").");
    }
    if (response.status() == 429 || response.status() >= 500) {
      requireSuccess(response, "credential validation");
    }
    return CredentialValidationResult.invalid(
        "Gemini returned HTTP " + response.status() + " during validation.");
  }

  @Override
  public ModelDiscovery discoverModels(CredentialContext context) {
    try {
      ProviderHttpTransport.Response response =
          transport.get(
              resolve(context, "/v1beta/models"),
              apiKeyHeaders(context.apiKey()),
              timeout(context));
      requireSuccess(response, "model discovery");
      JsonNode modelsNode = ProviderJson.node(ProviderJson.parse(response.text()), "models");
      List<DiscoveredModel> models = new ArrayList<>();
      if (modelsNode != null && modelsNode.isArray()) {
        for (int index = 0; index < modelsNode.size(); index++) {
          JsonNode item = modelsNode.get(index);
          String name = ProviderJson.text(item, "name");
          if (name == null || name.isBlank()) {
            continue;
          }
          String externalId =
              name.startsWith("models/") ? name.substring("models/".length()) : name;
          Capability capability = capabilityForGeminiModel(item, externalId);
          List<Capability> capabilities = List.of(capability);
          Optional<DiscoveredModel> catalog = staticEntry(externalId);
          String displayName = ProviderJson.text(item, "displayName");
          if (catalog.isPresent() && catalog.get().modelType() == capability) {
            DiscoveredModel entry = catalog.get();
            models.add(
                new DiscoveredModel(
                    entry.externalModelId(),
                    displayName == null || displayName.isBlank()
                        ? entry.displayName()
                        : displayName,
                    entry.modelType(),
                    entry.capabilities(),
                    CapabilitiesSource.STATIC_CATALOG,
                    entry.pricing(),
                    null));
            continue;
          }
          models.add(
              new DiscoveredModel(
                  externalId,
                  displayName == null || displayName.isBlank() ? externalId : displayName,
                  capability,
                  capabilities,
                  CapabilitiesSource.DISCOVERED,
                  capability == Capability.TEXT ? discoveredPricing(externalId) : Map.of(),
                  null));
        }
      }
      return models.isEmpty()
          ? ModelDiscovery.staticCatalog(staticCatalogModels())
          : ModelDiscovery.remote(models);
    } catch (ProviderCallException exception) {
      if (!staticCatalogModels().isEmpty()) {
        return ModelDiscovery.staticCatalog(staticCatalogModels());
      }
      throw exception;
    }
  }

  private Optional<DiscoveredModel> staticEntry(String externalModelId) {
    return staticCatalogModels().stream()
        .filter(entry -> entry.externalModelId().equals(externalModelId))
        .findFirst();
  }

  /**
   * Maps a Gemini model entry to the capability this adapter actually implements. The Gemini
   * listing is authoritative: text models carry {@code supportedGenerationMethods}, Veo models are
   * named {@code veo-*} and Imagen models {@code imagen-*} in Google's model catalogue.
   */
  private static Capability capabilityForGeminiModel(JsonNode item, String externalId) {
    String id = externalId == null ? "" : externalId.toLowerCase(java.util.Locale.ROOT);
    if (id.startsWith("veo") || id.contains("veo-")) {
      return Capability.VIDEO;
    }
    if (id.startsWith("imagen") || id.contains("imagen-")) {
      return Capability.IMAGE;
    }
    JsonNode methods = ProviderJson.node(item, "supportedGenerationMethods");
    if (methods != null && methods.isArray()) {
      for (JsonNode method : methods) {
        if ("generateContent".equalsIgnoreCase(method.asText())) {
          return Capability.TEXT;
        }
      }
    }
    Capability guessed = capabilityForName(id);
    return supportedCapabilityOrText(guessed);
  }

  private static Capability supportedCapabilityOrText(Capability capability) {
    if (capability == Capability.IMAGE || capability == Capability.VIDEO) {
      return capability;
    }
    return Capability.TEXT;
  }

  @Override
  public HealthCheckResult health(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/v1beta/models"), apiKeyHeaders(context.apiKey()), timeout(context));
    int latency = (int) response.latencyMs();
    if (response.success()) {
      return HealthCheckResult.of(HealthStatus.HEALTHY, latency, "Models endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return HealthCheckResult.of(
          HealthStatus.DOWN,
          latency,
          "Gemini rejected the credential (HTTP " + response.status() + ").");
    }
    return HealthCheckResult.of(
        response.status() >= 500 ? HealthStatus.DOWN : HealthStatus.DEGRADED,
        latency,
        "Gemini returned HTTP " + response.status() + ".");
  }

  /** Closest supported Imagen aspect ratio for a requested pixel size, or null when unknown. */
  private static String aspectRatio(int width, int height) {
    if (width <= 0 || height <= 0) {
      return null;
    }
    double ratio = (double) width / height;
    if (ratio < 0.85) {
      return "9:16";
    }
    if (ratio > 1.15) {
      return "16:9";
    }
    return "1:1";
  }

  private static String modelPath(String externalModelId) {
    String id =
        externalModelId.startsWith("models/")
            ? externalModelId.substring("models/".length())
            : externalModelId;
    return ProviderJson.urlEncode(id);
  }

  @Override
  public TextGenerationResult generate(TextGenerationRequest request) {
    CredentialContext context = request.context();
    Map<String, Object> payload = new LinkedHashMap<>();
    if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
      payload.put(
          "systemInstruction", Map.of("parts", List.of(Map.of("text", request.systemPrompt()))));
    }
    payload.put(
        "contents",
        List.of(Map.of("role", "user", "parts", List.of(Map.of("text", request.prompt())))));
    payload.put("generationConfig", Map.of("maxOutputTokens", request.maxOutputTokens()));
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(
                context,
                "/v1beta/models/" + modelPath(request.externalModelId()) + ":generateContent"),
            apiKeyHeaders(context.apiKey()),
            ProviderJson.write(payload),
            timeout(context));
    requireSuccess(response, "text generation");
    JsonNode root = ProviderJson.parse(response.text());
    StringBuilder text = new StringBuilder();
    JsonNode candidate = ProviderJson.first(ProviderJson.node(root, "candidates"));
    JsonNode parts =
        candidate == null
            ? null
            : ProviderJson.node(ProviderJson.node(candidate, "content"), "parts");
    if (parts != null && parts.isArray()) {
      for (int index = 0; index < parts.size(); index++) {
        String part = ProviderJson.text(parts.get(index), "text");
        if (part != null) {
          text.append(part);
        }
      }
    }
    if (text.isEmpty()) {
      String blockReason =
          ProviderJson.text(ProviderJson.node(root, "promptFeedback"), "blockReason");
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST,
          blockReason == null
              ? "Gemini returned no text content."
              : "Gemini blocked the prompt: " + blockReason);
    }
    JsonNode usageNode = ProviderJson.node(root, "usageMetadata");
    Integer promptTokens = ProviderJson.integer(usageNode, "promptTokenCount");
    Integer candidateTokens = ProviderJson.integer(usageNode, "candidatesTokenCount");
    TokenUsage usage =
        promptTokens != null && candidateTokens != null
            ? TokenUsage.reported(promptTokens, candidateTokens)
            : TokenUsage.none();
    return new TextGenerationResult(
        text.toString(), usage, null, ProviderJson.text(root, "responseId"), response.latencyMs());
  }

  @Override
  public ImageGenerationResult generate(ImageGenerationRequest request) {
    CredentialContext context = request.context();
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("instances", List.of(Map.of("prompt", request.prompt())));
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("sampleCount", 1);
    // Imagen derives the frame from aspectRatio ("9:16", "16:9", "1:1"); without it every image
    // comes back square and a vertical video has to letterbox it.
    String aspectRatio = aspectRatio(request.width(), request.height());
    if (aspectRatio != null) {
      parameters.put("aspectRatio", aspectRatio);
    }
    payload.put("parameters", parameters);
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/v1beta/models/" + modelPath(request.externalModelId()) + ":predict"),
            apiKeyHeaders(context.apiKey()),
            ProviderJson.write(payload),
            timeout(context));
    requireSuccess(response, "image generation");
    JsonNode root = ProviderJson.parse(response.text());
    JsonNode prediction = ProviderJson.first(ProviderJson.node(root, "predictions"));
    String encoded =
        prediction == null ? null : ProviderJson.text(prediction, "bytesBase64Encoded");
    if (encoded == null || encoded.isBlank()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Gemini returned no image data.");
    }
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(encoded);
    } catch (IllegalArgumentException exception) {
      throw new ProviderCallException(
          ProviderFailureType.UNKNOWN, false, "Gemini returned invalid base64 image data.");
    }
    String mimeType = ProviderJson.text(prediction, "mimeType");
    return new ImageGenerationResult(
        bytes,
        mimeType == null || mimeType.isBlank() ? "image/png" : mimeType,
        request.width(),
        request.height(),
        TokenUsage.none(),
        null,
        response.latencyMs());
  }

  @Override
  public VideoGenerationResult generate(VideoGenerationRequest request) {
    CredentialContext context = request.context();
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("sampleCount", 1);
    parameters.put("durationSeconds", request.durationSeconds());
    if (request.aspectRatio() != null && !request.aspectRatio().isBlank()) {
      parameters.put("aspectRatio", request.aspectRatio());
    }
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("instances", List.of(Map.of("prompt", request.prompt())));
    payload.put("parameters", parameters);
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/v1beta/models/" + modelPath(request.externalModelId()) + ":predict"),
            apiKeyHeaders(context.apiKey()),
            ProviderJson.write(payload),
            timeout(context));
    requireSuccess(response, "video generation");
    JsonNode root = ProviderJson.parse(response.text());
    JsonNode prediction = ProviderJson.first(ProviderJson.node(root, "predictions"));
    String encoded =
        prediction == null ? null : ProviderJson.text(prediction, "bytesBase64Encoded");
    if (encoded == null || encoded.isBlank()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Gemini returned no video data.");
    }
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(encoded);
    } catch (IllegalArgumentException exception) {
      throw new ProviderCallException(
          ProviderFailureType.UNKNOWN, false, "Gemini returned invalid base64 video data.");
    }
    String mimeType = ProviderJson.text(prediction, "mimeType");
    return new VideoGenerationResult(
        bytes,
        mimeType == null || mimeType.isBlank() ? "video/mp4" : mimeType,
        request.durationSeconds(),
        TokenUsage.none(),
        null,
        response.latencyMs());
  }
}
