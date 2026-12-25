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
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * OpenAI-compatible provider adapter for user-supplied endpoints (FR-AI-015). Implements only the
 * capabilities it actually calls: TEXT via {@code /chat/completions} and IMAGE via {@code
 * /images/generations} with inline base64 responses. Capability detection for remote models is
 * conservative (TEXT unless the model name clearly indicates another modality).
 */
@Component
public class OpenAiCompatibleProviderAdapter
    implements ProviderAdapter, TextGenerationProvider, ImageGenerationProvider {

  protected final ProviderHttpTransport transport;

  public OpenAiCompatibleProviderAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "openai_compatible";
  }

  @Override
  public String displayName() {
    return "OpenAI-compatible endpoint";
  }

  @Override
  public String vendor() {
    return "Custom";
  }

  @Override
  public String defaultBaseUrl() {
    return "https://api.openai.com/v1";
  }

  @Override
  public boolean customEndpoint() {
    return true;
  }

  @Override
  public Set<Capability> supportedCapabilities() {
    return Set.of(Capability.TEXT, Capability.IMAGE);
  }

  @Override
  public List<DiscoveredModel> staticCatalogModels() {
    return List.of();
  }

  @Override
  public CredentialValidationResult validate(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/models"), ProviderJson.bearer(context.apiKey()), timeout(context));
    if (response.success()) {
      return CredentialValidationResult.valid("Models endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return CredentialValidationResult.invalid(
          "Provider rejected the credential (HTTP " + response.status() + ").");
    }
    if (response.status() == 429 || response.status() >= 500) {
      requireSuccess(response, "credential validation");
    }
    return CredentialValidationResult.invalid(
        "Models endpoint returned HTTP " + response.status() + ".");
  }

  @Override
  public ModelDiscovery discoverModels(CredentialContext context) {
    try {
      ProviderHttpTransport.Response response =
          transport.get(
              resolve(context, "/models"), ProviderJson.bearer(context.apiKey()), timeout(context));
      requireSuccess(response, "model discovery");
      JsonNode root = ProviderJson.parse(response.text());
      JsonNode data = ProviderJson.node(root, "data");
      List<DiscoveredModel> models = new ArrayList<>();
      if (data != null && data.isArray()) {
        for (int index = 0; index < data.size(); index++) {
          JsonNode item = data.get(index);
          String externalId = ProviderJson.text(item, "id");
          if (externalId == null || externalId.isBlank()) {
            continue;
          }
          Capability capability = capabilityForName(externalId);
          if (!supportedCapabilities().contains(capability)) {
            capability = Capability.TEXT;
          }
          models.add(
              model(
                  externalId,
                  externalId,
                  capability,
                  CapabilitiesSource.DISCOVERED,
                  Map.of(),
                  null));
        }
      }
      if (models.isEmpty() && !staticCatalogModels().isEmpty()) {
        return ModelDiscovery.staticCatalog(staticCatalogModels());
      }
      return ModelDiscovery.remote(models);
    } catch (ProviderCallException exception) {
      if (!staticCatalogModels().isEmpty()) {
        return ModelDiscovery.staticCatalog(staticCatalogModels());
      }
      throw exception;
    }
  }

  @Override
  public HealthCheckResult health(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/models"), ProviderJson.bearer(context.apiKey()), timeout(context));
    int latency = (int) response.latencyMs();
    if (response.success()) {
      return HealthCheckResult.of(HealthStatus.HEALTHY, latency, "Models endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return HealthCheckResult.of(
          HealthStatus.DOWN,
          latency,
          "Credential rejected by provider (HTTP " + response.status() + ").");
    }
    if (response.status() >= 500) {
      return HealthCheckResult.of(
          HealthStatus.DOWN, latency, "Provider returned HTTP " + response.status() + ".");
    }
    return HealthCheckResult.of(
        HealthStatus.DEGRADED, latency, "Provider returned HTTP " + response.status() + ".");
  }

  @Override
  public TextGenerationResult generate(TextGenerationRequest request) {
    CredentialContext context = request.context();
    List<Map<String, Object>> messages = new ArrayList<>();
    if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
      messages.add(Map.of("role", "system", "content", request.systemPrompt()));
    }
    messages.add(Map.of("role", "user", "content", request.prompt()));
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", request.externalModelId());
    body.put("messages", messages);
    body.put("max_tokens", request.maxOutputTokens());
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/chat/completions"),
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
          ProviderFailureType.INVALID_REQUEST, "Provider returned no text content.");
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
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", request.externalModelId());
    body.put("prompt", request.prompt());
    body.put("n", 1);
    if (request.width() > 0 && request.height() > 0) {
      body.put("size", request.width() + "x" + request.height());
    }
    body.put("response_format", "b64_json");
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/images/generations"),
            ProviderJson.bearer(context.apiKey()),
            ProviderJson.write(body),
            timeout(context));
    requireSuccess(response, "image generation");
    JsonNode root = ProviderJson.parse(response.text());
    JsonNode item = ProviderJson.first(ProviderJson.node(root, "data"));
    String encoded = item == null ? null : ProviderJson.text(item, "b64_json");
    if (encoded == null || encoded.isBlank()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Provider returned no inline image data.");
    }
    byte[] imageBytes;
    try {
      imageBytes = Base64.getDecoder().decode(encoded);
    } catch (IllegalArgumentException exception) {
      throw new ProviderCallException(
          ProviderFailureType.UNKNOWN, false, "Provider returned invalid base64 image data.");
    }
    return new ImageGenerationResult(
        imageBytes,
        "image/png",
        request.width(),
        request.height(),
        TokenUsage.none(),
        null,
        response.latencyMs());
  }
}
