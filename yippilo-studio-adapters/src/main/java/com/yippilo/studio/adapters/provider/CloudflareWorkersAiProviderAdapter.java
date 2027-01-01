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
import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider;
import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.WordTiming;
import com.yippilo.studio.application.provider.ai.TextGenerationProvider;
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Cloudflare Workers AI adapter (FR-AI-001, FR-AI-005, FR-AI-006, FR-AI-015). Uses the
 * account-scoped REST API under {@code
 * https://api.cloudflare.com/client/v4/accounts/<ACCOUNT_ID>/ai}: model search via {@code
 * /models/search} and inference via {@code /run/<model>} with a Cloudflare API token Bearer
 * credential. Only TEXT and IMAGE are claimed; the account id is part of the provider base URL
 * because it is user specific.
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

  /** Default pause for a Workers AI "out of capacity" rejection when no Retry-After is sent. */
  private static final Duration CAPACITY_RETRY_HINT = Duration.ofSeconds(2);

  /** Upper bound for one capacity backoff step. */
  private static final Duration MAX_CAPACITY_BACKOFF = Duration.ofSeconds(10);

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

  /**
   * Workers AI image models whose input schema declares {@code width}/{@code height}, mapped to the
   * largest side each accepts. Requests are validated against the model schema and unknown fields
   * are rejected with error 5006 ("Additional or unevaluated properties"), so a frame size is only
   * sent to these models. {@code @cf/black-forest-labs/flux-1-schnell} for example declares only
   * {@code prompt} and {@code steps} with {@code additionalProperties: false} and always answers
   * with a square image, which the renderer fits over a blurred backdrop.
   *
   * @see <a href="https://developers.cloudflare.com/ai/models/">Workers AI model schemas</a>
   */
  private static final Map<String, Integer> FRAME_SIZE_LIMITS =
      Map.of(
          "@cf/leonardo/phoenix-1.0", 2048,
          "@cf/leonardo/lucid-origin", 2500);

  private final ProviderHttpTransport transport;
  private final CloudflareWorkersAiThrottle throttle;
  private final ProviderRateLimiter requestLimiter;
  private final ProviderRateLimiter imageLimiter;

  /** Adapter without pacing (tests, or when no throttle policy is wired). */
  public CloudflareWorkersAiProviderAdapter(ProviderHttpTransport transport) {
    this(transport, CloudflareWorkersAiThrottle.disabled());
  }

  @Autowired
  public CloudflareWorkersAiProviderAdapter(
      ProviderHttpTransport transport, CloudflareWorkersAiThrottle throttle) {
    this.transport = transport;
    this.throttle = throttle == null ? CloudflareWorkersAiThrottle.disabled() : throttle;
    this.requestLimiter = new ProviderRateLimiter(this.throttle.requestsPerMinute(), Duration.ZERO);
    this.imageLimiter =
        new ProviderRateLimiter(
            this.throttle.imageRequestsPerMinute(), this.throttle.imageMinInterval());
  }

  /** Reserves a send slot so this account stays inside the paced Cloudflare request budget. */
  private void pace(CredentialContext context, boolean image) {
    String account = context.baseUrl().toString();
    requestLimiter.acquire(account);
    if (image) {
      imageLimiter.acquire(account);
    }
  }

  /**
   * POSTs an inference request through the account's request pacer. Workers AI answers "Out of
   * capacity" (code 3040, HTTP 429) when its model pool is saturated; that is transient, so it is
   * retried a couple of times — honouring {@code Retry-After} when Cloudflare sends one — before
   * the failure is surfaced to the caller.
   */
  private ProviderHttpTransport.Response runInference(
      CredentialContext context,
      String modelId,
      Map<String, Object> body,
      String action,
      boolean image) {
    URI uri = resolve(context, "/run/" + modelId);
    Map<String, String> headers = ProviderJson.bearer(context.apiKey());
    String json = ProviderJson.write(body);
    Duration timeout = timeout(context);
    int attempt = 0;
    while (true) {
      pace(context, image);
      ProviderHttpTransport.Response response = transport.postJson(uri, headers, json, timeout);
      if (attempt >= throttle.capacityRetries() || !capacityRejected(response)) {
        return response;
      }
      attempt++;
      sleep(retryDelay(response, attempt));
    }
  }

  /**
   * True for Cloudflare's transient "out of capacity" / throttling rejections (3040 or bare 429).
   */
  private static boolean capacityRejected(ProviderHttpTransport.Response response) {
    if (response.status() != 429) {
      return false;
    }
    Integer code = cloudflareErrorCode(response);
    return code == null || code == 3040;
  }

  private Duration retryDelay(ProviderHttpTransport.Response response, int attempt) {
    Duration hint = response.retryAfter();
    Duration backoff = throttle.capacityBackoff().multipliedBy(attempt);
    Duration delay = hint == null || hint.compareTo(backoff) < 0 ? backoff : hint;
    return delay.compareTo(MAX_CAPACITY_BACKOFF) > 0 ? MAX_CAPACITY_BACKOFF : delay;
  }

  private static void sleep(Duration delay) {
    if (delay == null || delay.isZero() || delay.isNegative()) {
      return;
    }
    try {
      Thread.sleep(delay.toMillis());
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderCallException(
          ProviderFailureType.UNAVAILABLE,
          "Interrupted while waiting to retry a Cloudflare capacity error.");
    }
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
    pace(context, false);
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
    pace(context, false);
    ProviderHttpTransport.Response response =
        transport.get(
            resolve(context, "/models/search?page=1&per_page=100"),
            ProviderJson.bearer(context.apiKey()),
            timeout(context));
    requireCloudflareSuccess(response, "model discovery");
    JsonNode root = ProviderJson.parse(response.text());
    requireSuccessFlag(root, "model discovery");
    JsonNode result = ProviderJson.node(root, "result");
    List<DiscoveredModel> models = new ArrayList<>();
    if (result != null && result.isArray()) {
      for (JsonNode item : result) {
        String id = ProviderJson.text(item, "id");
        String name = ProviderJson.text(item, "name");
        String modelId = modelId(id, name);
        if (modelId == null) {
          continue;
        }
        Capability capability = capabilityForModel(item, modelId);
        if (capability == null) {
          continue; // unsupported modality (embeddings, translation, …) — never claimed
        }
        String displayName = displayName(name, modelId);
        Map<String, Object> pricing =
            capability == Capability.TEXT
                ? TEXT_PRICING_SNAPSHOT.getOrDefault(modelId, APPROXIMATE_TEXT_PRICING)
                : UNKNOWN_IMAGE_PRICING;
        models.add(
            new DiscoveredModel(
                modelId,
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
    pace(context, false);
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
        runInference(context, modelId, body, "text generation", false);
    requireCloudflareSuccess(response, "text generation");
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
    // Sending width/height to a model whose schema does not declare them fails with error 5006
    // ("Additional or unevaluated properties"), so the frame size only goes to the models that
    // support it, clamped to the maximum side the model documents.
    Integer maxFrameSide = FRAME_SIZE_LIMITS.get(modelId);
    if (maxFrameSide != null && request.width() > 0 && request.height() > 0) {
      body.put("width", Math.min(request.width(), maxFrameSide));
      body.put("height", Math.min(request.height(), maxFrameSide));
    }
    ProviderHttpTransport.Response response =
        runInference(context, modelId, body, "image generation", true);
    requireCloudflareSuccess(response, "image generation");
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
    // Report the frame the model actually returned, not the requested one: a model without
    // frame-size support answers with its own (usually square) size, and recording the requested
    // 9:16 size would make the renderer cover-crop a square image.
    Integer resultWidth = request.width() > 0 ? Integer.valueOf(request.width()) : null;
    Integer resultHeight = request.height() > 0 ? Integer.valueOf(request.height()) : null;
    int[] measured = measureImage(imageBytes);
    if (measured != null) {
      resultWidth = measured[0];
      resultHeight = measured[1];
    }
    return new ImageGenerationResult(
        imageBytes,
        mimeType,
        resultWidth,
        resultHeight,
        TokenUsage.none(),
        null,
        response.latencyMs());
  }

  /**
   * Cloudflare Workers AI also implements Whisper transcription and text-to-speech models under
   * {@code /run/<model>}. Only the modalities listed in supportedCapabilities are ever dispatched.
   */
  @Override
  public SpeechRecognitionProvider.TranscriptionResult transcribe(
      SpeechRecognitionProvider.TranscriptionRequest request) {
    CredentialContext context = request.context();
    requireAccountId(context);
    String modelId = requireModelId(request.externalModelId());
    Map<String, Object> body = new LinkedHashMap<>();
    // Workers AI speech recognition takes the audio as an array of unsigned byte values: the
    // Workers binding accepts a base64 string, but the REST schema declares
    // `oneOf[object{audio: number[]}, string]` and rejects `{"audio": "<base64>"}` with error 5006.
    body.put("audio", unsignedBytes(request.audioBytes()));
    ProviderHttpTransport.Response response =
        runInference(context, modelId, body, "transcription", false);
    requireCloudflareSuccess(response, "transcription");
    JsonNode root = ProviderJson.parse(response.text());
    requireSuccessFlag(root, "transcription");
    JsonNode result = ProviderJson.node(root, "result");
    String transcript = ProviderJson.text(result, "text");
    if (transcript == null || transcript.isBlank()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "Cloudflare returned no transcript.");
    }
    return new SpeechRecognitionProvider.TranscriptionResult(
        transcript,
        null,
        List.of(),
        TokenUsage.none(),
        null,
        response.latencyMs(),
        transcriptWords(result));
  }

  /**
   * Audio bytes as the unsigned integers (0–255) the Workers AI speech-recognition input schema
   * declares for {@code audio}.
   */
  private static int[] unsignedBytes(byte[] bytes) {
    int[] values = new int[bytes.length];
    for (int index = 0; index < bytes.length; index++) {
      values[index] = bytes[index] & 0xFF;
    }
    return values;
  }

  /**
   * Word timestamps of a Workers AI transcription: {@code result.words[]} carries {@code word},
   * {@code start} and {@code end} (seconds) for {@code @cf/openai/whisper} and the Whisper turbo
   * models. A model that reports no timings — or a real-time model such as
   * {@code @cf/deepgram/flux}, whose words carry only a confidence — yields an empty list, and the
   * renderer falls back to estimated caption timing.
   */
  private static List<WordTiming> transcriptWords(JsonNode result) {
    JsonNode nodes = result == null ? null : ProviderJson.node(result, "words");
    if (nodes == null || !nodes.isArray()) {
      return List.of();
    }
    List<WordTiming> words = new ArrayList<>();
    for (JsonNode node : nodes) {
      String word = ProviderJson.text(node, "word");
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
        runInference(context, modelId, body, "speech generation", false);
    requireCloudflareSuccess(response, "speech generation");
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

  /**
   * Resolves the model identifier Cloudflare's {@code /run/<model>} endpoint expects. The live
   * Model Search response reports an internal universal UUID in {@code id} and the canonical
   * {@code @cf/<author>/<model>} name in {@code name}, while older captures report the canonical
   * name in {@code id} — prefer whichever field looks like a model name so {@code id} is never a
   * non-callable UUID.
   */
  private static String modelId(String id, String name) {
    if (isCanonicalModelName(id)) {
      return id;
    }
    if (isCanonicalModelName(name)) {
      return name;
    }
    if (name != null && !name.isBlank()) {
      return name;
    }
    return id == null || id.isBlank() ? null : id;
  }

  private static boolean isCanonicalModelName(String value) {
    return value != null && !value.isBlank() && (value.startsWith("@") || value.contains("/"));
  }

  private static String displayName(String name, String modelId) {
    return name == null || name.isBlank() || name.equals(modelId) ? modelId : name;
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

  /**
   * Classifies a Cloudflare failure using the provider's documented error codes (see
   * developers.cloudflare.com/workers-ai/platform/errors) before falling back to the generic
   * HTTP-status mapping, and carries any {@code Retry-After} hint to the retry loop.
   */
  private static void requireCloudflareSuccess(
      ProviderHttpTransport.Response response, String action) {
    if (response.success()) {
      return;
    }
    ProviderCallException typed =
        cloudflareFailure(parseQuietly(response.text()), response, action);
    if (typed != null) {
      throw typed;
    }
    requireSuccess(response, action);
  }

  private static ProviderCallException cloudflareFailure(
      JsonNode root, ProviderHttpTransport.Response response, String action) {
    Integer code = cloudflareErrorCode(root);
    if (code == null) {
      return null;
    }
    String detail = cloudflareErrorDetail(root);
    String suffix = detail == null ? "" : " " + detail;
    Duration hint = response == null ? null : response.retryAfter();
    return switch (code) {
      case 3036, 4006 ->
          new ProviderCallException(
              ProviderFailureType.RATE_LIMITED,
              false,
              "Cloudflare's daily free Workers AI allocation (10,000 neurons) is exhausted; upgrade"
                  + " to the Workers Paid plan or try again tomorrow."
                  + suffix);
      case 3040 ->
          new ProviderCallException(
              ProviderFailureType.RATE_LIMITED,
              true,
              "Cloudflare Workers AI is temporarily out of capacity during "
                  + action
                  + "."
                  + suffix,
              hint == null ? CAPACITY_RETRY_HINT : hint);
      case 3007 ->
          new ProviderCallException(
              ProviderFailureType.TIMEOUT,
              true,
              "Cloudflare timed out during " + action + "." + suffix,
              hint);
      case 5035, 5016 ->
          new ProviderCallException(
              ProviderFailureType.CONFIGURATION,
              "Cloudflare requires a Workers Paid plan or a signed model agreement for this model."
                  + suffix);
      case 5018, 3041, 3023 ->
          new ProviderCallException(
              ProviderFailureType.AUTHENTICATION,
              "Cloudflare did not allow this account to run the model." + suffix);
      case 8007 ->
          new ProviderCallException(
              ProviderFailureType.CONTENT_FILTERED,
              false,
              "Cloudflare's prompt filter rejected the "
                  + action
                  + " prompt (error code 8007)."
                  + suffix);
      default ->
          new ProviderCallException(
              ProviderFailureType.INVALID_REQUEST,
              "Cloudflare rejected " + action + " (error code " + code + ")." + suffix);
    };
  }

  private static Integer cloudflareErrorCode(ProviderHttpTransport.Response response) {
    return cloudflareErrorCode(parseQuietly(response.text()));
  }

  private static Integer cloudflareErrorCode(JsonNode root) {
    JsonNode errors = root == null ? null : root.get("errors");
    if (errors == null || !errors.isArray() || errors.isEmpty()) {
      return null;
    }
    return ProviderJson.integer(errors.get(0), "code");
  }

  private static String cloudflareErrorDetail(JsonNode root) {
    JsonNode errors = root == null ? null : root.get("errors");
    if (errors == null || !errors.isArray() || errors.isEmpty()) {
      return null;
    }
    String message = ProviderJson.text(errors.get(0), "message");
    if (message == null || message.isBlank()) {
      return null;
    }
    String flattened = message.replaceAll("\\s+", " ").trim();
    // Workers AI prefixes its error text with "AiError:" once per wrapping layer ("AiError:
    // AiError: Input prompt contains NSFW content."), which is noise in a creator-facing message.
    flattened = flattened.replaceAll("^(?:AiError:\\s*)+", "").trim();
    if (flattened.isEmpty()) {
      return null;
    }
    return flattened.length() > 160 ? flattened.substring(0, 160) + "…" : flattened;
  }

  private static JsonNode parseQuietly(String body) {
    if (body == null || body.isBlank()) {
      return null;
    }
    try {
      return ProviderJson.parse(body);
    } catch (RuntimeException ignored) {
      return null;
    }
  }

  private static void requireSuccessFlag(JsonNode root, String action) {
    JsonNode success = root == null ? null : root.get("success");
    if (success != null && success.isBoolean() && !success.asBoolean()) {
      ProviderCallException typed = cloudflareFailure(root, null, action);
      if (typed != null) {
        throw typed;
      }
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

  /**
   * Width/height read from the encoded image header (no pixel decode), or {@code null} when the
   * bytes are not an image format ImageIO understands.
   */
  private static int[] measureImage(byte[] bytes) {
    try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
      if (input == null) {
        return null;
      }
      Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) {
        return null;
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput(input);
        return new int[] {reader.getWidth(0), reader.getHeight(0)};
      } finally {
        reader.dispose();
      }
    } catch (IOException | RuntimeException exception) {
      return null;
    }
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
