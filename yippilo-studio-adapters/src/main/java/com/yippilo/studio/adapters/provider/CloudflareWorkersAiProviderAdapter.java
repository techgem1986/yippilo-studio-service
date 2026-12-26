package com.yippilo.studio.adapters.provider;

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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Cloudflare Workers AI adapter (FR-AI-001, FR-AI-005, FR-AI-006, FR-AI-015). Uses the
 * account-scoped REST API under {@code
 * https://api.cloudflare.com/client/v4/accounts/<ACCOUNT_ID>/ai}: model search via {@code
 * /models/search} and inference via {@code /run/<model>} with a Cloudflare API token Bearer
 * credential. Only TEXT and IMAGE are claimed; the account id is part of the provider base URL
 * because it is workspace specific.
 */
@Component
public class CloudflareWorkersAiProviderAdapter
    implements ProviderAdapter,
        TextGenerationProvider,
        ImageGenerationProvider,
        com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider,
        com.yippilo.studio.application.provider.ai.SpeechGenerationProvider {

  /** Placeholder used in the seeded base URL until the user supplies their account id. */
  public static final String ACCOUNT_PLACEHOLDER = "YOUR_ACCOUNT_ID";

  static final String DEFAULT_BASE_URL =
      "https://api.cloudflare.com/client/v4/accounts/" + ACCOUNT_PLACEHOLDER + "/ai";

  private static final String ACCOUNT_HINT =
      "Set your Cloudflare account id in the provider Base URL, e.g."
          + " https://api.cloudflare.com/client/v4/accounts/<ACCOUNT_ID>/ai, then validate again.";

  private static final String PRICING_NOTE =
      "Cloudflare Workers AI pricing snapshot 2026-12; verify current pricing";

  private static final Map<String, Map<String, Object>> TEXT_PRICING_SNAPSHOT =
      Map.of(
          "@cf/meta/llama-3.1-8b-instruct",
          Map.of(
              "inputPer1k",
              0.000045,
              "outputPer1k",
              0.000384,
              "currency",
              "USD",
              "note",
              PRICING_NOTE),
          "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
          Map.of(
              "inputPer1k",
              0.000293,
              "outputPer1k",
              0.002253,
              "currency",
              "USD",
              "note",
              PRICING_NOTE));

  private static final Map<String, Object> APPROXIMATE_TEXT_PRICING =
      Map.of(
          "inputPer1k",
          0.0001,
          "outputPer1k",
          0.0005,
          "currency",
          "USD",
          "note",
          "approximate Cloudflare Workers AI text pricing snapshot 2026-12; verify current pricing");

  private static final Map<String, Object> UNKNOWN_IMAGE_PRICING =
      Map.of(
          "note",
          "Cloudflare image model pricing is not published by the models API; verify current pricing"
              + " before configuring budgets");

  private final ProviderHttpTransport transport;

  public CloudflareWorkersAiProviderAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "cloudflare_workers_ai";
  }

  @Override
  public String displayName() {
    return "Cloudflare Workers AI";
  }

  @Override
  public String vendor() {
    return "Cloudflare";
  }

  @Override
  public String defaultBaseUrl() {
    return DEFAULT_BASE_URL;
  }

  @Override
  public boolean customEndpoint() {
    return false;
  }

  @Override
  public Set<Capability> supportedCapabilities() {
    return Set.of(Capability.TEXT, Capability.IMAGE, Capability.TRANSCRIBE, Capability.SPEECH);
  }

  @Override
  public List<DiscoveredModel> staticCatalogModels() {
    return List.of();
  }

  @Override
  public CredentialValidationResult validate(CredentialContext context) {
    if (missingAccountId(context)) {
      return CredentialValidationResult.invalid(ACCOUNT_HINT);
    }
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/models/search?page=1&per_page=1"),
            ProviderJson.bearer(context.apiKey()),
            timeout(context));
    if (response.success()) {
      return CredentialValidationResult.valid("Cloudflare Workers AI models endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return CredentialValidationResult.invalid(
          "Cloudflare rejected the credential (HTTP " + response.status() + ").");
    }
    if (response.status() == 429 || response.status() >= 500) {
      requireSuccess(response, "credential validation");
    }
    return CredentialValidationResult.invalid(
        "Cloudflare models endpoint returned HTTP " + response.status() + ".");
  }

  @Override
  public ModelDiscovery discoverModels(CredentialContext context) {
    requireAccountId(context);
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/models/search?page=1&per_page=100"),
            ProviderJson.bearer(context.apiKey()),
            timeout(context));
    requireSuccess(response, "model discovery");
    JsonNode root = ProviderJson.parse(response.text());
    requireSuccessFlag(root, "model discovery");
    JsonNode result = ProviderJson.node(root, "result");
    List<DiscoveredModel> models = new ArrayList<>();
    if (result != null && result.isArray()) {
      for (JsonNode item : result) {
        String id = ProviderJson.text(item, "id");
        if (id == null || id.isBlank()) {
          continue;
        }
        Capability capability = capabilityForModel(item, id);
        if (capability == null) {
          continue; // unsupported modality (embeddings, translation, …) — never claimed
        }
        String name = ProviderJson.text(item, "name");
        String displayName = name == null || name.isBlank() ? id : name;
        Map<String, Object> pricing =
            capability == Capability.TEXT
                ? TEXT_PRICING_SNAPSHOT.getOrDefault(id, APPROXIMATE_TEXT_PRICING)
                : UNKNOWN_IMAGE_PRICING;
        models.add(
            new DiscoveredModel(
                id,
                displayName,
                capability,
                List.of(capability),
                CapabilitiesSource.DISCOVERED,
                pricing,
                null));
      }
    }
    return ModelDiscovery.remote(models);
  }

  @Override
  public HealthCheckResult health(CredentialContext context) {
    if (missingAccountId(context)) {
      return HealthCheckResult.of(HealthStatus.DOWN, null, ACCOUNT_HINT);
    }
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/models/search?page=1&per_page=1"),
            ProviderJson.bearer(context.apiKey()),
            timeout(context));
    int latency = (int) response.latencyMs();
    if (response.success()) {
      return HealthCheckResult.of(
          HealthStatus.HEALTHY, latency, "Cloudflare Workers AI models endpoint reachable.");
    }
    if (response.status() == 401 || response.status() == 403) {
      return HealthCheckResult.of(
          HealthStatus.DOWN,
          latency,
          "Cloudflare rejected the credential (HTTP " + response.status() + ").");
    }
    if (response.status() >= 500) {
      return HealthCheckResult.of(
          HealthStatus.DOWN, latency, "Cloudflare returned HTTP " + response.status() + ".");
    }
    return HealthCheckResult.of(
        HealthStatus.DEGRADED, latency, "Cloudflare returned HTTP " + response.status() + ".");
  }

  @Override
  public TextGenerationResult generate(TextGenerationRequest request) {
    CredentialContext context = request.context();
    requireAccountId(context);
    String modelId = requireModelId(request.externalModelId());
    List<Map<String, Object>> messages = new ArrayList<>();
    if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
      messages.add(Map.of("role", "system", "content", request.systemPrompt()));
    }
    messages.add(Map.of("role", "user", "content", request.prompt()));
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("messages", messages);
    body.put("max_tokens", request.maxOutputTokens());
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/run/" + modelId),
            ProviderJson.bearer(context.apiKey()),
            ProviderJson.write(body),
            timeout(context));
    requireSuccess(response, "text generation");
    JsonNode root = ProviderJson.parse(response.text());
    requireSuccessFlag(root, "text generation");
    JsonNode result = ProviderJson.node(root, "result");
    String text;
    if (result != null && result.isTextual()) {
      text = result.asText();
    } else {
      text = ProviderJson.text(result, "response");
    }
    if (text == null || text.isBlank()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Cloudflare returned no text content.");
    }
    TokenUsage usage = usageOf(result, root);
    String providerRequestId = ProviderJson.text(root, "id");
    if (providerRequestId == null && result != null) {
      providerRequestId = ProviderJson.text(result, "id");
    }
    return new TextGenerationResult(text, usage, null, providerRequestId, response.latencyMs());
  }

  @Override
  public ImageGenerationResult generate(ImageGenerationRequest request) {
    CredentialContext context = request.context();
    requireAccountId(context);
    String modelId = requireModelId(request.externalModelId());
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("prompt", request.prompt());
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/run/" + modelId),
            ProviderJson.bearer(context.apiKey()),
            ProviderJson.write(body),
            timeout(context));
    requireSuccess(response, "image generation");
    byte[] imageBytes;
    String mimeType;
    String contentType =
        response.contentType() == null ? "" : response.contentType().toLowerCase(Locale.ROOT);
    if (contentType.startsWith("image/")) {
      imageBytes = response.body();
      mimeType = contentType.split(";")[0].trim();
    } else {
      JsonNode root = ProviderJson.parse(response.text());
      requireSuccessFlag(root, "image generation");
      JsonNode result = ProviderJson.node(root, "result");
      String encoded = ProviderJson.text(result, "image");
      if (encoded == null || encoded.isBlank()) {
        encoded = firstTextualImage(ProviderJson.node(result, "images"));
      }
      if (encoded == null || encoded.isBlank()) {
        throw new ProviderCallException(
            ProviderFailureType.INVALID_REQUEST, "Cloudflare returned no image data.");
      }
      int comma = encoded.indexOf(',');
      if (encoded.startsWith("data:") && comma > 0) {
        encoded = encoded.substring(comma + 1);
      }
      try {
        imageBytes = Base64.getDecoder().decode(encoded);
      } catch (IllegalArgumentException exception) {
        throw new ProviderCallException(
            ProviderFailureType.UNKNOWN, false, "Cloudflare returned invalid base64 image data.");
      }
      mimeType = sniffImageMime(imageBytes);
    }
    if (imageBytes == null || imageBytes.length == 0) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Cloudflare returned no image data.");
    }
    return new ImageGenerationResult(
        imageBytes,
        mimeType,
        request.width() > 0 ? request.width() : null,
        request.height() > 0 ? request.height() : null,
        TokenUsage.none(),
        null,
        response.latencyMs());
  }

  /**
   * Cloudflare Workers AI also implements Whisper transcription and text-to-speech models under
   * {@code /run/<model>}. Only the modalities listed in supportedCapabilities are ever dispatched.
   */
  @Override
  public com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.TranscriptionResult
      transcribe(
          com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.TranscriptionRequest
              request) {
    CredentialContext context = request.context();
    requireAccountId(context);
    String modelId = requireModelId(request.externalModelId());
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("audio", Base64.getEncoder().encodeToString(request.audioBytes()));
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/run/" + modelId),
            ProviderJson.bearer(context.apiKey()),
            ProviderJson.write(body),
            timeout(context));
    requireSuccess(response, "transcription");
    JsonNode root = ProviderJson.parse(response.text());
    requireSuccessFlag(root, "transcription");
    JsonNode result = ProviderJson.node(root, "result");
    String transcript = ProviderJson.text(result, "text");
    if (transcript == null || transcript.isBlank()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Cloudflare returned no transcript.");
    }
    return new com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider
        .TranscriptionResult(
        transcript, null, java.util.List.of(), TokenUsage.none(), null, response.latencyMs());
  }

  @Override
  public com.yippilo.studio.application.provider.ai.SpeechGenerationProvider.SpeechGenerationResult
      generate(
          com.yippilo.studio.application.provider.ai.SpeechGenerationProvider
                  .SpeechGenerationRequest
              request) {
    CredentialContext context = request.context();
    requireAccountId(context);
    String modelId = requireModelId(request.externalModelId());
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("prompt", request.text());
    if (request.voice() != null && !request.voice().isBlank()) {
      body.put("lang", request.voice());
    }
    ProviderHttpTransport.Response response =
        transport.postJson(
            resolve(context, "/run/" + modelId),
            ProviderJson.bearer(context.apiKey()),
            ProviderJson.write(body),
            timeout(context));
    requireSuccess(response, "speech generation");
    byte[] audioBytes;
    String mimeType = "audio/mpeg";
    if (response.contentType() != null && response.contentType().startsWith("audio/")) {
      audioBytes = response.body();
      mimeType = response.contentType().split(";")[0].trim();
    } else {
      JsonNode root = ProviderJson.parse(response.text());
      requireSuccessFlag(root, "speech generation");
      String encoded = ProviderJson.text(ProviderJson.node(root, "result"), "audio");
      if (encoded == null || encoded.isBlank()) {
        throw new ProviderCallException(
            ProviderFailureType.INVALID_REQUEST, "Cloudflare returned no audio data.");
      }
      try {
        audioBytes = Base64.getDecoder().decode(encoded);
      } catch (IllegalArgumentException exception) {
        throw new ProviderCallException(
            ProviderFailureType.UNKNOWN, false, "Cloudflare returned invalid base64 audio data.");
      }
    }
    return new com.yippilo.studio.application.provider.ai.SpeechGenerationProvider
        .SpeechGenerationResult(
        audioBytes, mimeType, TokenUsage.none(), null, response.latencyMs());
  }

  private static void requireAccountId(CredentialContext context) {
    if (missingAccountId(context)) {
      throw new ProviderCallException(ProviderFailureType.CONFIGURATION, ACCOUNT_HINT);
    }
  }

  private static boolean missingAccountId(CredentialContext context) {
    String base = context.baseUrl().toString().toLowerCase(Locale.ROOT);
    return base.contains(ACCOUNT_PLACEHOLDER.toLowerCase(Locale.ROOT));
  }

  private static String requireModelId(String externalModelId) {
    if (externalModelId == null
        || externalModelId.isBlank()
        || externalModelId.contains("..")
        || externalModelId.contains("?")
        || externalModelId.contains("#")
        || externalModelId.contains(" ")) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Invalid Cloudflare model id.");
    }
    return externalModelId;
  }

  /** Maps a Cloudflare model task name to a capability this adapter implements, or null. */
  private static Capability capabilityForTask(String taskName) {
    String name = taskName == null ? "" : taskName.toLowerCase(Locale.ROOT).trim();
    if (name.equals("text generation")
        || name.contains("text generation")
        || name.contains("text-generation")) {
      return Capability.TEXT;
    }
    if (name.contains("text-to-image")
        || name.contains("text to image")
        || name.contains("image generation")) {
      return Capability.IMAGE;
    }
    if (name.contains("speech recognition")
        || name.contains("automatic speech recognition")
        || name.contains("whisper")) {
      return Capability.TRANSCRIBE;
    }
    if (name.contains("text-to-speech") || name.contains("text to speech")) {
      return Capability.SPEECH;
    }
    return null;
  }

  /** Task-name-first capability mapping for a Cloudflare model entry, with an id-based fallback. */
  private static Capability capabilityForModel(JsonNode item, String id) {
    Capability fromTask =
        capabilityForTask(ProviderJson.text(ProviderJson.node(item, "task"), "name"));
    if (fromTask != null) {
      return fromTask;
    }
    String lower = id == null ? "" : id.toLowerCase(Locale.ROOT);
    if (lower.contains("whisper") || lower.contains("speech-recognition")) {
      return Capability.TRANSCRIBE;
    }
    if (lower.contains("melotts") || lower.contains("aura")) {
      return Capability.SPEECH;
    }
    if (lower.contains("stable-diffusion") || lower.contains("flux")) {
      return Capability.IMAGE;
    }
    if (lower.contains("llama") || lower.contains("qwen") || lower.contains("mistral")) {
      return Capability.TEXT;
    }
    return null;
  }

  private static void requireSuccessFlag(JsonNode root, String action) {
    JsonNode success = root == null ? null : root.get("success");
    if (success != null && success.isBoolean() && !success.asBoolean()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST,
          "Cloudflare reported an error during " + action + ".");
    }
  }

  private static TokenUsage usageOf(JsonNode result, JsonNode root) {
    JsonNode usage =
        result != null && result.isObject() ? ProviderJson.node(result, "usage") : null;
    if (usage == null && root != null && root.isObject()) {
      usage = ProviderJson.node(root, "usage");
    }
    if (usage == null) {
      return TokenUsage.none();
    }
    Integer input = ProviderJson.integer(usage, "prompt_tokens");
    if (input == null) {
      input = ProviderJson.integer(usage, "input_tokens");
    }
    Integer output = ProviderJson.integer(usage, "completion_tokens");
    if (output == null) {
      output = ProviderJson.integer(usage, "output_tokens");
    }
    if (input != null && output != null) {
      return TokenUsage.reported(input, output);
    }
    return TokenUsage.none();
  }

  private static String firstTextualImage(JsonNode imagesNode) {
    if (imagesNode == null || !imagesNode.isArray() || imagesNode.isEmpty()) {
      return null;
    }
    JsonNode first = imagesNode.get(0);
    if (first == null) {
      return null;
    }
    if (first.isTextual()) {
      return first.asText();
    }
    String image = ProviderJson.text(first, "image");
    return image != null ? image : ProviderJson.text(first, "b64_json");
  }

  private static String sniffImageMime(byte[] bytes) {
    if (bytes.length >= 8
        && (bytes[0] & 0xFF) == 0x89
        && bytes[1] == 0x50
        && bytes[2] == 0x4E
        && bytes[3] == 0x47) {
      return "image/png";
    }
    if (bytes.length >= 3
        && (bytes[0] & 0xFF) == 0xFF
        && (bytes[1] & 0xFF) == 0xD8
        && (bytes[2] & 0xFF) == 0xFF) {
      return "image/jpeg";
    }
    if (bytes.length >= 3 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') {
      return "image/gif";
    }
    if (bytes.length >= 12
        && bytes[0] == 'R'
        && bytes[1] == 'I'
        && bytes[2] == 'F'
        && bytes[3] == 'F'
        && bytes[8] == 'W'
        && bytes[9] == 'E'
        && bytes[10] == 'B'
        && bytes[11] == 'P') {
      return "image/webp";
    }
    return "image/png";
  }
}
