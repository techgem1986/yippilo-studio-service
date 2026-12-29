package com.yippilo.studio.adapters.provider;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.DiscoveredModel;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Shared helpers for provider adapters: URL joining, error classification and capability guesses.
 */
final class ProviderAdapterSupport {

  private ProviderAdapterSupport() {}

  static Duration timeout(CredentialContext context) {
    return Duration.ofSeconds(Math.max(1, context.timeoutSeconds()));
  }

  static URI resolve(CredentialContext context, String path) {
    String base = context.baseUrl().toString();
    while (base.endsWith("/")) {
      base = base.substring(0, base.length() - 1);
    }
    String suffix = path.startsWith("/") ? path : "/" + path;
    return URI.create(base + suffix);
  }

  /** Throws a classified {@link ProviderCallException} unless the response is 2xx. */
  static void requireSuccess(ProviderHttpTransport.Response response, String action) {
    if (response.success()) {
      return;
    }
    int status = response.status();
    if (status == 401 || status == 403) {
      throw new ProviderCallException(
          ProviderFailureType.AUTHENTICATION,
          "Provider rejected the credential during " + action + " (HTTP " + status + ").");
    }
    if (status == 408) {
      // Some providers (e.g. Cloudflare Workers AI code 3007) report an inference timeout as 408.
      throw new ProviderCallException(
          ProviderFailureType.TIMEOUT,
          true,
          "Provider timed out during " + action + " (HTTP 408).",
          response.retryAfter());
    }
    if (status == 429) {
      throw new ProviderCallException(
          ProviderFailureType.RATE_LIMITED,
          true,
          "Provider rate-limited " + action + " (HTTP 429).",
          response.retryAfter());
    }
    if (status >= 500) {
      throw new ProviderCallException(
          ProviderFailureType.UNAVAILABLE,
          true,
          "Provider is unavailable during " + action + " (HTTP " + status + ").",
          response.retryAfter());
    }
    throw new ProviderCallException(
        ProviderFailureType.INVALID_REQUEST,
        "Provider rejected " + action + " (HTTP " + status + ").");
  }

  /**
   * Conservative capability mapping from a model name when a provider listing does not include
   * modality metadata. Unknown names default to TEXT only — never a broader claim.
   */
  static Capability capabilityForName(String modelId) {
    String name = modelId == null ? "" : modelId.toLowerCase(Locale.ROOT);
    if (name.contains("whisper") || name.contains("transcribe")) {
      return Capability.TRANSCRIBE;
    }
    if (name.contains("tts") || name.contains("speech") || name.contains("audio")) {
      return Capability.SPEECH;
    }
    if (name.contains("dall-e")
        || name.contains("dalle")
        || name.contains("flux")
        || name.contains("stable-diffusion")
        || name.contains("sdxl")
        || name.contains("imagen")
        || name.contains("image")) {
      return Capability.IMAGE;
    }
    if (name.contains("veo") || name.contains("sora") || name.contains("video")) {
      return Capability.VIDEO;
    }
    if (name.contains("music") || name.contains("suno") || name.contains("udio")) {
      return Capability.MUSIC;
    }
    return Capability.TEXT;
  }

  static DiscoveredModel model(
      String externalModelId,
      String displayName,
      Capability capability,
      CapabilitiesSource source,
      Map<String, Object> pricing,
      Integer latencyMs) {
    return new DiscoveredModel(
        externalModelId,
        displayName == null || displayName.isBlank() ? externalModelId : displayName,
        capability,
        List.of(capability),
        source,
        pricing == null ? Map.of() : pricing,
        latencyMs);
  }
}
