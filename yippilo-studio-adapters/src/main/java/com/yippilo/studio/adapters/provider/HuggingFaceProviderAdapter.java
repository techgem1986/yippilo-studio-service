package com.yippilo.studio.adapters.provider;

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
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Hugging Face Inference Providers adapter (SRS §4.2 "configured inference models"). Uses the
 * serverless router at {@code https://router.huggingface.co}: OpenAI-compatible chat completions
 * under {@code /v1/chat/completions}, model listing under {@code /v1/models} (with per-provider
 * pricing) and text-to-image via the {@code hf-inference} route {@code
 * /hf-inference/models/{model}}. TEXT and IMAGE are the modalities actually implemented; the legacy
 * api-inference host was retired by Hugging Face.
 */
@Component
public class HuggingFaceProviderAdapter
    implements ProviderAdapter, TextGenerationProvider, ImageGenerationProvider {

  private static final String VALIDATION_PROBE_MODEL = "__yippilo_validation_probe__";

  private final ProviderHttpTransport transport;

  public HuggingFaceProviderAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "huggingface";
  }

  @Override
  public String displayName() {
    return "Hugging Face";
  }

  @Override
  public String vendor() {
    return "Hugging Face";
  }

  @Override
  public String defaultBaseUrl() {
    return "https://router.huggingface.co";
  }

  @Override
  public boolean customEndpoint() {
    return false;
  }

  @Override
  public Set<Capability> supportedCapabilities() {
    return Set.of(Capability.TEXT, Capability.IMAGE);
  }

  @Override
  public List<DiscoveredModel> staticCatalogModels() {
    return List.of(
        model(
            "meta-llama/Llama-3.1-8B-Instruct",
            "Llama 3.1 8B Instruct",
            Capability.TEXT,
            CapabilitiesSource.STATIC_CATALOG,
            Map.of(
                "inputPer1k",
                0.0002,
                "outputPer1k",
                0.0004,
                "currency",
                "USD",
                "note",
                "static catalog snapshot; verify current pricing"),
            null),
        model(
            "black-forest-labs/FLUX.1-schnell",
            "FLUX.1 schnell",
            Capability.IMAGE,
            CapabilitiesSource.STATIC_CATALOG,
            Map.of(
                "perImage",
                0.005,
                "currency",
                "USD",
                "note",
                "static catalog snapshot; verify current pricing"),
            null));
  }

  /**
   * Sends an intentionally non-existent model probe to verify the token without generating text.
   */
  private ProviderHttpTransport.Response probe(CredentialContext context) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("model", VALIDATION_PROBE_MODEL);
    payload.put("messages", List.of(Map.of("role", "user", "content", "ping")));
    payload.put("max_tokens", 1);
    return transport.postJson(
        resolve(context, "/v1/chat/completions"),
        ProviderJson.bearer(context.apiKey()),
        ProviderJson.write(payload),
        timeout(context));
  }

  @Override
  public CredentialValidationResult validate(CredentialContext context) {
    ProviderHttpTransport.Response response = probe(context);
    if (response.status() == 401 || response.status() == 403) {
      return CredentialValidationResult.invalid(
          "Hugging Face rejected the credential (HTTP "
              + response.status()
              + "). Use a fine-grained token with the 'Make calls to Inference Providers'"
              + " permission.");
    }
    if (response.status() == 429 || response.status() >= 500) {
      requireSuccess(response, "credential validation");
    }
    // Authentication is enforced before model resolution: a non-auth rejection of the probe model
    // (400/404/422) proves the token was accepted without triggering any billable generation.
    if (response.success()
        || response.status() == 400
        || response.status() == 404
        || response.status() == 405
        || response.status() == 422) {
      return CredentialValidationResult.valid(
          "Hugging Face inference router accepted the token (probe without generation returned"
              + " HTTP "
              + response.status()
              + ").");
    }
    return CredentialValidationResult.invalid(
        "Hugging Face inference router returned HTTP " + response.status() + " during validation.");
  }

  @Override
  public ModelDiscovery discoverModels(CredentialContext context) {
    try {
      ProviderHttpTransport.Response response =
          transport.get(
              resolve(context, "/v1/models"),
              ProviderJson.bearer(context.apiKey()),
              timeout(context));
      if (!response.success()) {
        return ModelDiscovery.staticCatalog(staticCatalogModels());
      }
      JsonNode root = ProviderJson.parse(response.text());
      JsonNode data = ProviderJson.node(root, "data");
      List<DiscoveredModel> models = new ArrayList<>();
      if (data != null && data.isArray()) {
        for (JsonNode item : data) {
          String id = ProviderJson.text(item, "id");
          if (id == null || id.isBlank() || id.length() > 200 || !supportsTextOutput(item)) {
            continue;
          }
          models.add(
              new DiscoveredModel(
                  id,
                  id,
                  Capability.TEXT,
                  List.of(Capability.TEXT),
                  CapabilitiesSource.DISCOVERED,
                  pricingFrom(item),
                  null));
        }
      }
      return models.isEmpty()
          ? ModelDiscovery.staticCatalog(staticCatalogModels())
          : ModelDiscovery.remote(models);
    } catch (ProviderCallException exception) {
      return ModelDiscovery.staticCatalog(staticCatalogModels());
    }
  }

  private static boolean supportsTextOutput(JsonNode item) {
    JsonNode architecture = ProviderJson.node(item, "architecture");
    JsonNode outputs = ProviderJson.node(architecture, "output_modalities");
    if (outputs == null || !outputs.isArray()) {
      return true; // no modality metadata: the router list is chat/text models
    }
    for (JsonNode modality : outputs) {
      if ("text".equalsIgnoreCase(modality.asText())) {
        return true;
      }
    }
    return false;
  }

  private static Map<String, Object> pricingFrom(JsonNode item) {
    JsonNode providers = ProviderJson.node(item, "providers");
    if (providers != null && providers.isArray()) {
      for (JsonNode provider : providers) {
        String status = ProviderJson.text(provider, "status");
        if (status != null && !status.isBlank() && !"live".equalsIgnoreCase(status)) {
          continue;
        }
        JsonNode pricing = ProviderJson.node(provider, "pricing");
        BigDecimal input = ProviderJson.decimal(pricing, "input");
        BigDecimal output = ProviderJson.decimal(pricing, "output");
        if (input == null || output == null || input.signum() < 0 || output.signum() < 0) {
          continue;
        }
        String providerName = ProviderJson.text(provider, "provider_name");
        if (providerName == null || providerName.isBlank()) {
          providerName = ProviderJson.text(provider, "provider");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("inputPer1k", input.movePointLeft(3));
        result.put("outputPer1k", output.movePointLeft(3));
        result.put("currency", "USD");
        result.put(
            "note",
            "Hugging Face router pricing"
                + (providerName == null || providerName.isBlank() ? "" : " via " + providerName)
                + " (listed per 1M tokens, converted to per 1K); verify current pricing");
        return result;
      }
    }
    return Map.of(
        "note",
        "Hugging Face router did not publish pricing for this model; verify current pricing");
  }

  @Override
  public HealthCheckResult health(CredentialContext context) {
    ProviderHttpTransport.Response response = probe(context);
    int latency = (int) response.latencyMs();
    if (response.status() == 401 || response.status() == 403) {
      return HealthCheckResult.of(
          HealthStatus.DOWN,
          latency,
          "Hugging Face rejected the credential (HTTP " + response.status() + ").");
    }
    if (response.status() == 429) {
      return HealthCheckResult.of(
          HealthStatus.DEGRADED, latency, "Hugging Face rate-limited the probe (HTTP 429).");
    }
    if (response.status() >= 500) {
      return HealthCheckResult.of(
          HealthStatus.DOWN, latency, "Hugging Face returned HTTP " + response.status() + ".");
    }
    if (response.success()
        || response.status() == 400
        || response.status() == 404
        || response.status() == 405
        || response.status() == 422) {
      return HealthCheckResult.of(
          HealthStatus.HEALTHY, latency, "Inference router reachable and token accepted.");
    }
    return HealthCheckResult.of(
        HealthStatus.DEGRADED, latency, "Hugging Face returned HTTP " + response.status() + ".");
  }

  @Override
  public TextGenerationResult generate(TextGenerationRequest request) {
    CredentialContext context = request.context();
    String modelId = safeModelId(request.externalModelId(), false);
    List<Map<String, Object>> messages = new ArrayList<>();
    if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
      messages.add(Map.of("role", "system", "content", request.systemPrompt()));
    }
    messages.add(Map.of("role", "user", "content", request.prompt()));
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", modelId);
    body.put("messages", messages);
    body.put("max_tokens", request.maxOutputTokens());
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/v1/chat/completions"),
            ProviderJson.bearer(context.apiKey()),
            ProviderJson.write(body),
            timeout(context));
    requireSuccess(response, "text generation");
    JsonNode root = ProviderJson.parse(response.text());
    JsonNode choice = ProviderJson.first(ProviderJson.node(root, "choices"));
    String text =
        choice == null ? null : ProviderJson.text(ProviderJson.node(choice, "message"), "content");
    if (text == null || text.isBlank()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Hugging Face returned no text content.");
    }
    JsonNode usageNode = ProviderJson.node(root, "usage");
    Integer promptTokens = ProviderJson.integer(usageNode, "prompt_tokens");
    Integer completionTokens = ProviderJson.integer(usageNode, "completion_tokens");
    TokenUsage usage =
        promptTokens != null && completionTokens != null
            ? TokenUsage.reported(promptTokens, completionTokens)
            : TokenUsage.none();
    return new TextGenerationResult(
        text, usage, null, ProviderJson.text(root, "id"), response.latencyMs());
  }

  @Override
  public ImageGenerationResult generate(ImageGenerationRequest request) {
    CredentialContext context = request.context();
    String modelId = safeModelId(request.externalModelId(), true);
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("inputs", request.prompt());
    if (request.width() > 0 && request.height() > 0) {
      Map<String, Object> parameters = new LinkedHashMap<>();
      parameters.put("width", request.width());
      parameters.put("height", request.height());
      payload.put("parameters", parameters);
    }
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/hf-inference/models/" + modelId),
            ProviderJson.bearer(context.apiKey()),
            ProviderJson.write(payload),
            timeout(context));
    requireSuccess(response, "image generation");
    String contentType = response.contentType() == null ? "" : response.contentType();
    if (!contentType.startsWith("image/")) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Hugging Face returned no image bytes.");
    }
    String mimeType =
        contentType.contains(";")
            ? contentType.substring(0, contentType.indexOf(';')).trim()
            : contentType;
    return new ImageGenerationResult(
        response.body(),
        mimeType.isBlank() ? "image/png" : mimeType,
        request.width() > 0 ? request.width() : null,
        request.height() > 0 ? request.height() : null,
        TokenUsage.none(),
        null,
        response.latencyMs());
  }

  private static String safeModelId(String modelId, boolean requireOrgRepo) {
    if (modelId == null
        || modelId.isBlank()
        || modelId.startsWith("/")
        || modelId.contains("..")
        || modelId.contains("?")
        || modelId.contains("#")
        || modelId.contains(" ")) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Invalid Hugging Face model id.");
    }
    if (requireOrgRepo
        && !modelId.matches("^[A-Za-z0-9][A-Za-z0-9_.-]*/[A-Za-z0-9][A-Za-z0-9_.-]*$")) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Invalid Hugging Face model id.");
    }
    return modelId;
  }
}
