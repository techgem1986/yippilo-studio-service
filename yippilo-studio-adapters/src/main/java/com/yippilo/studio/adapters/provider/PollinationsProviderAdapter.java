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
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Pollinations image adapter (SRS §4.2). Pollinations does not require an API key: validation
 * checks endpoint reachability and the static catalog is labelled as a snapshot rather than remote
 * discovery. Only IMAGE is implemented.
 */
@Component
public class PollinationsProviderAdapter implements ProviderAdapter, ImageGenerationProvider {

  private final ProviderHttpTransport transport;

  public PollinationsProviderAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "pollinations";
  }

  @Override
  public String displayName() {
    return "Pollinations AI";
  }

  @Override
  public String vendor() {
    return "Pollinations";
  }

  @Override
  public String defaultBaseUrl() {
    return "https://image.pollinations.ai";
  }

  @Override
  public boolean customEndpoint() {
    return false;
  }

  @Override
  public Set<Capability> supportedCapabilities() {
    return Set.of(Capability.IMAGE);
  }

  @Override
  public List<DiscoveredModel> staticCatalogModels() {
    Map<String, Object> pricing =
        Map.of(
            "perImage", 0,
            "currency", "USD",
            "note", "static catalog snapshot; Pollinations free-tier terms may change");
    return List.of(
        model("flux", "FLUX", Capability.IMAGE, CapabilitiesSource.STATIC_CATALOG, pricing, null),
        model(
            "turbo", "Turbo", Capability.IMAGE, CapabilitiesSource.STATIC_CATALOG, pricing, null));
  }

  private static Map<String, String> minimalHeaders() {
    return Map.of("Accept", "application/json");
  }

  private URI root(CredentialContext context) {
    return URI.create(context.baseUrl().toString() + "/");
  }

  @Override
  public CredentialValidationResult validate(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(root(context), minimalHeaders(), timeout(context));
    if (response.success()) {
      return CredentialValidationResult.valid(
          "Pollinations endpoint reachable (no API key required).");
    }
    if (response.status() == 429 || response.status() >= 500) {
      requireSuccess(response, "credential validation");
    }
    if (response.status() == 401 || response.status() == 403) {
      return CredentialValidationResult.unvalidated(
          "Pollinations returned HTTP "
              + response.status()
              + "; the public endpoint may not accept this base URL.");
    }
    return CredentialValidationResult.invalid(
        "Pollinations returned HTTP " + response.status() + ".");
  }

  @Override
  public ModelDiscovery discoverModels(CredentialContext context) {
    return ModelDiscovery.staticCatalog(staticCatalogModels());
  }

  @Override
  public HealthCheckResult health(CredentialContext context) {
    ProviderHttpTransport.Response response =
        transport.get(root(context), minimalHeaders(), timeout(context));
    int latency = (int) response.latencyMs();
    if (response.success()) {
      return HealthCheckResult.of(
          HealthStatus.HEALTHY, latency, "Pollinations endpoint reachable.");
    }
    return HealthCheckResult.of(
        response.status() >= 500 ? HealthStatus.DOWN : HealthStatus.DEGRADED,
        latency,
        "Pollinations returned HTTP " + response.status() + ".");
  }

  @Override
  public ImageGenerationResult generate(ImageGenerationRequest request) {
    CredentialContext context = request.context();
    int width = request.width() > 0 ? request.width() : 1024;
    int height = request.height() > 0 ? request.height() : 1024;
    String path =
        "/prompt/"
            + ProviderJson.urlEncode(request.prompt())
            + "?width="
            + width
            + "&height="
            + height
            + "&nologo=true&model="
            + ProviderJson.urlEncode(request.externalModelId());
    ProviderHttpTransport.Response response =
        transport.get(resolve(context, path), Map.of("Accept", "image/*"), timeout(context));
    requireSuccess(response, "image generation");
    String contentType = response.contentType() == null ? "" : response.contentType();
    if (!contentType.startsWith("image/")) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Pollinations returned no image bytes.");
    }
    String mimeType =
        contentType.contains(";")
            ? contentType.substring(0, contentType.indexOf(';')).trim()
            : contentType;
    return new ImageGenerationResult(
        response.body(),
        mimeType.isBlank() ? "image/jpeg" : mimeType,
        width,
        height,
        TokenUsage.none(),
        null,
        response.latencyMs());
  }
}
