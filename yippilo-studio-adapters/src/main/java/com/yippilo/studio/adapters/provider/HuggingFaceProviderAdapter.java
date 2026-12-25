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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Hugging Face inference adapter (SRS §4.2 "configured inference models"). Models are a configured
 * static catalog; TEXT and IMAGE are the modalities actually implemented. The inference host has no
 * guaranteed lightweight validation endpoint, so validation reports UNVALIDATED with an explicit
 * message when the endpoint does not respond with a verdict.
 */
@Component
public class HuggingFaceProviderAdapter
    implements ProviderAdapter, TextGenerationProvider, ImageGenerationProvider {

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
    return "https://api-inference.huggingface.co";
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
                "perImage", 0.005,
                "currency", "USD",
                "note", "static catalog snapshot; verify current pricing"),
            null));
  }

  @Override
  public CredentialValidationResult validate(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/models?limit=1"),
            ProviderJson.bearer(context.apiKey()),
            timeout(context));
    if (response.success()) {
      return CredentialValidationResult.valid("Models endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return CredentialValidationResult.invalid(
          "Hugging Face rejected the credential (HTTP " + response.status() + ").");
    }
    if (response.status() == 404 || response.status() == 405) {
      return CredentialValidationResult.unvalidated(
          "Hugging Face does not expose a lightweight validation endpoint; the key is verified on first generation.");
    }
    requireSuccess(response, "credential validation");
    return CredentialValidationResult.invalid(
        "Hugging Face returned HTTP " + response.status() + ".");
  }

  @Override
  public ModelDiscovery discoverModels(CredentialContext context) {
    return ModelDiscovery.staticCatalog(staticCatalogModels());
  }

  @Override
  public HealthCheckResult health(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/models?limit=1"),
            ProviderJson.bearer(context.apiKey()),
            timeout(context));
    int latency = (int) response.latencyMs();
    if (response.success()) {
      return HealthCheckResult.of(HealthStatus.HEALTHY, latency, "Models endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return HealthCheckResult.of(
          HealthStatus.DOWN,
          latency,
          "Hugging Face rejected the credential (HTTP " + response.status() + ").");
    }
    if (response.status() == 404 || response.status() == 405) {
      return HealthCheckResult.of(
          HealthStatus.DEGRADED,
          latency,
          "Hugging Face is reachable but model listing is not available (HTTP "
              + response.status()
              + ").");
    }
    return HealthCheckResult.of(
        response.status() >= 500 ? HealthStatus.DOWN : HealthStatus.DEGRADED,
        latency,
        "Hugging Face returned HTTP " + response.status() + ".");
  }

  @Override
  public TextGenerationResult generate(TextGenerationRequest request) {
    CredentialContext context = request.context();
    String prompt =
        (request.systemPrompt() == null || request.systemPrompt().isBlank()
                ? ""
                : request.systemPrompt() + "\n\n")
            + request.prompt();
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("max_new_tokens", request.maxOutputTokens());
    parameters.put("return_full_text", false);
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("inputs", prompt);
    payload.put("parameters", parameters);
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/models/" + request.externalModelId()),
            ProviderJson.bearer(context.apiKey()),
            ProviderJson.write(payload),
            timeout(context));
    requireSuccess(response, "text generation");
    JsonNode root = ProviderJson.parse(response.text());
    JsonNode first = root.isArray() ? ProviderJson.first(root) : root;
    String text = first == null ? null : ProviderJson.text(first, "generated_text");
    if (text == null || text.isBlank()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Hugging Face returned no text content.");
    }
    return new TextGenerationResult(text, TokenUsage.none(), null, null, response.latencyMs());
  }

  @Override
  public ImageGenerationResult generate(ImageGenerationRequest request) {
    CredentialContext context = request.context();
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("inputs", request.prompt());
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/models/" + request.externalModelId()),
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
        request.width(),
        request.height(),
        TokenUsage.none(),
        null,
        response.latencyMs());
  }
}
