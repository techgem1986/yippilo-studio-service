package com.yippilo.studio.adapters.provider;

import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.model;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.requireSuccess;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.resolve;
import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.timeout;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.CredentialValidationResult;
import com.yippilo.studio.application.provider.ai.DiscoveredModel;
import com.yippilo.studio.application.provider.ai.HealthCheckResult;
import com.yippilo.studio.application.provider.ai.ImageAnalysisProvider;
import com.yippilo.studio.application.provider.ai.ModelDiscovery;
import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.HealthStatus;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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
 * Google Cloud Vision text detection (P2.3, REQ-VQ-03). The adapter only implements {@link
 * ImageAnalysisProvider}: it reads a generated picture and reports the text the model found — it is
 * not a text generator, and it never claims a picture is clean when the call failed.
 *
 * <p>Google's REST endpoint takes the API key as a query parameter ({@code ?key=…}) and a base64
 * image body. Costs are billed per image; the static catalog carries that unit price so budget
 * admission can refuse the call.
 */
@Component
public class GoogleCloudVisionProviderAdapter implements ProviderAdapter, ImageAnalysisProvider {

  static final String DEFAULT_BASE_URL = "https://vision.googleapis.com";

  /** The single OCR model this adapter offers; Vision has no per-model ids for text detection. */
  static final String OCR_MODEL_ID = "google-cloud-vision/ocr";

  private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
  private static final String GENERIC_FORBIDDEN_DETAIL =
      "Google Cloud Vision denied the request (HTTP 403). Verify that the Vision API is enabled, "
          + "billing is active, and this key's API and IP restrictions allow vision.googleapis.com.";

  private final ProviderHttpTransport transport;

  public GoogleCloudVisionProviderAdapter(ProviderHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String providerCode() {
    return "google_vision";
  }

  @Override
  public String displayName() {
    return "Google Cloud Vision (OCR)";
  }

  @Override
  public String vendor() {
    return "Google Cloud";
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
    return Set.of(Capability.VISION);
  }

  @Override
  public List<DiscoveredModel> staticCatalogModels() {
    Map<String, Object> pricing =
        Map.of(
            "perImage",
            new BigDecimal("0.0015"),
            "currency",
            "USD",
            "note",
            "Google Cloud Vision TEXT_DETECTION list price per image (first 1,000/month free)");
    return List.of(
        model(
            OCR_MODEL_ID,
            "Cloud Vision — text detection",
            Capability.VISION,
            CapabilitiesSource.STATIC_CATALOG,
            pricing,
            null));
  }

  @Override
  public CredentialValidationResult validate(CredentialContext context) {
    // Vision has no cheap ping: a one-pixel image through the same annotate call is the cheapest
    // way to prove the key and the endpoint both answer.
    try {
      analyse(
          new ImageAnalysisRequest(
              context, OCR_MODEL_ID, onePixelPng(), "image/png", null, "credential-validation"));
      return CredentialValidationResult.valid("Google Cloud Vision accepted the API key.");
    } catch (ProviderCallException exception) {
      if (exception.failureType() == ProviderFailureType.AUTHENTICATION) {
        return CredentialValidationResult.invalid(
            "Google Cloud Vision rejected the API key (" + exception.getMessage() + ").");
      }
      return CredentialValidationResult.unvalidated(exception.getMessage());
    }
  }

  @Override
  public ModelDiscovery discoverModels(CredentialContext context) {
    return ModelDiscovery.staticCatalog(staticCatalogModels());
  }

  @Override
  public HealthCheckResult health(CredentialContext context) {
    try {
      ImageAnalysisResult probe =
          analyse(
              new ImageAnalysisRequest(
                  context, OCR_MODEL_ID, onePixelPng(), "image/png", null, "health-check"));
      return HealthCheckResult.of(
          HealthStatus.HEALTHY, (int) probe.latencyMs(), "OCR endpoint answered");
    } catch (ProviderCallException exception) {
      HealthStatus status =
          exception.failureType() == ProviderFailureType.AUTHENTICATION
                  || exception.failureType() == ProviderFailureType.CONFIGURATION
              ? HealthStatus.DOWN
              : HealthStatus.DEGRADED;
      return HealthCheckResult.of(status, null, exception.getMessage());
    } catch (RuntimeException exception) {
      return HealthCheckResult.of(HealthStatus.DEGRADED, null, exception.getMessage());
    }
  }

  @Override
  public ImageAnalysisResult analyse(ImageAnalysisRequest request) {
    if (request.imageBytes() == null || request.imageBytes().length == 0) {
      throw new IllegalArgumentException("imageBytes must not be empty");
    }
    if (request.imageBytes().length > MAX_IMAGE_BYTES) {
      throw new IllegalArgumentException(
          "the picture is larger than the 20 MB Vision request limit");
    }
    Map<String, Object> image = new LinkedHashMap<>();
    image.put("content", Base64.getEncoder().encodeToString(request.imageBytes()));
    Map<String, Object> feature = new LinkedHashMap<>();
    feature.put("type", "TEXT_DETECTION");
    feature.put("maxResults", 20);
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("image", image);
    item.put("features", List.of(feature));
    if (request.languageHint() != null && !request.languageHint().isBlank()) {
      item.put("imageContext", Map.of("languageHints", List.of(request.languageHint().trim())));
    }
    String body = ProviderJson.write(Map.of("requests", List.of(item)));

    URI uri =
        URI.create(
            resolve(request.context(), "/v1/images:annotate")
                + "?key="
                + ProviderJson.urlEncode(request.context().apiKey()));
    ProviderHttpTransport.Response response =
        transport.postJson(
            uri,
            Map.of("Accept", "application/json", "Content-Type", "application/json"),
            body,
            timeout(request.context()));
    requireVisionSuccess(response);

    JsonNode root = ProviderJson.parse(new String(response.body(), StandardCharsets.UTF_8));
    JsonNode answer = ProviderJson.first(ProviderJson.node(root, "responses"));
    if (answer == null) {
      throw new IllegalArgumentException("Vision returned no response object");
    }
    JsonNode error = ProviderJson.node(answer, "error");
    if (error != null) {
      throw new IllegalArgumentException("Vision error: " + ProviderJson.text(error, "message"));
    }
    return new ImageAnalysisResult(
        detections(answer),
        TokenUsage.none(),
        null,
        ProviderJson.text(root, "requestId"),
        response.latencyMs());
  }

  private static void requireVisionSuccess(ProviderHttpTransport.Response response) {
    if (response.success()) {
      return;
    }
    String reason = errorReason(response);
    String detail = errorDetail(reason);
    if (detail != null) {
      ProviderFailureType failureType =
          "API_KEY_INVALID".equals(reason)
              ? ProviderFailureType.AUTHENTICATION
              : ProviderFailureType.CONFIGURATION;
      throw new ProviderCallException(failureType, detail);
    }
    if (response.status() == 403) {
      throw new ProviderCallException(ProviderFailureType.CONFIGURATION, GENERIC_FORBIDDEN_DETAIL);
    }
    requireSuccess(response, "image text detection");
  }

  private static String errorReason(ProviderHttpTransport.Response response) {
    try {
      JsonNode error = ProviderJson.node(ProviderJson.parse(response.text()), "error");
      String reason = firstErrorReason(ProviderJson.node(error, "details"));
      if (reason == null) {
        reason = firstErrorReason(ProviderJson.node(error, "errors"));
      }
      if (reason == null) {
        reason = ProviderJson.text(error, "status");
      }
      if (reason == null) {
        String message = ProviderJson.text(error, "message");
        if (message != null && message.toLowerCase(Locale.ROOT).contains("api key not valid")) {
          return "API_KEY_INVALID";
        }
      }
      return reason;
    } catch (ProviderCallException exception) {
      return null;
    }
  }

  private static String firstErrorReason(JsonNode errors) {
    if (errors == null || !errors.isArray()) {
      return null;
    }
    for (JsonNode error : errors) {
      String reason = ProviderJson.text(error, "reason");
      if (reason != null && !reason.isBlank()) {
        return reason;
      }
    }
    return null;
  }

  private static String errorDetail(String reason) {
    if (reason == null) {
      return null;
    }
    return switch (reason) {
      case "API_KEY_INVALID" ->
          "Google Cloud Vision rejected the API key. Confirm it is valid and belongs to the intended project.";
      case "SERVICE_DISABLED" ->
          "Enable the Cloud Vision API for the Google Cloud project associated with this key.";
      case "BILLING_DISABLED" ->
          "Enable billing for the Google Cloud project associated with this key.";
      case "API_KEY_SERVICE_BLOCKED" ->
          "This API key's API restrictions must allow vision.googleapis.com.";
      case "API_KEY_HTTP_REFERRER_BLOCKED" ->
          "HTTP-referrer restrictions block this server-side request. Use a key with server-compatible restrictions.";
      case "API_KEY_IP_ADDRESS_BLOCKED" ->
          "This server's public egress IP is not allowed by the API key's IP restrictions.";
      case "API_KEY_ANDROID_APP_BLOCKED", "API_KEY_IOS_APP_BLOCKED" ->
          "This mobile-app-restricted API key cannot be used by the server.";
      default -> null;
    };
  }

  /**
   * The detected text. Vision returns the whole text once in {@code textAnnotations[0]} followed by
   * one entry per word; the word entries carry the per-word confidence, so the line is emitted with
   * the mean confidence of its words (null when Vision reports none).
   */
  private static List<DetectedText> detections(JsonNode answer) {
    JsonNode annotations = ProviderJson.node(answer, "textAnnotations");
    if (annotations == null || !annotations.isArray() || annotations.isEmpty()) {
      return List.of();
    }
    String fullText = ProviderJson.text(annotations.get(0), "description");
    List<Double> confidences = new ArrayList<>();
    for (int index = 1; index < annotations.size(); index++) {
      Double confidence = ProviderJson.number(annotations.get(index), "confidence");
      if (confidence != null) {
        confidences.add(confidence);
      }
    }
    Double meanConfidence =
        confidences.isEmpty()
            ? null
            : confidences.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
    String normalized = fullText == null ? "" : fullText.strip();
    return normalized.isEmpty() ? List.of() : List.of(new DetectedText(normalized, meanConfidence));
  }

  /** A 1×1 transparent PNG: the smallest picture Vision accepts for a key/health probe. */
  private static byte[] onePixelPng() {
    return Base64.getDecoder()
        .decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");
  }
}
