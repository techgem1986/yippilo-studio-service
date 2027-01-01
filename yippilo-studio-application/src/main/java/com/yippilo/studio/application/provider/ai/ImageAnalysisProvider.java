package com.yippilo.studio.application.provider.ai;

import java.math.BigDecimal;
import java.util.List;

/**
 * Image-analysis capability port (P2.3, REQ-VQ-03): reads a generated picture. Implemented only by
 * adapters that really can inspect an image — a text model that hallucinates a caption is not a
 * validator.
 *
 * <p>The result is deliberately modest: the text found in the picture with the provider's own
 * confidence, or an explicit "nothing readable here". A check that could not run is reported by the
 * caller as {@code UNKNOWN}, never as a pass.
 */
public interface ImageAnalysisProvider {

  /** What to look for; the adapter maps it onto its own request shape. */
  record ImageAnalysisRequest(
      CredentialContext context,
      String externalModelId,
      byte[] imageBytes,
      String mimeType,
      /** BCP-47 language hint, or null to let the provider detect the script. */
      String languageHint,
      String requestId) {}

  /** One detected word or line of text in the picture. */
  record DetectedText(String text, Double confidence) {}

  record ImageAnalysisResult(
      List<DetectedText> detections,
      /** Token usage where the provider reports one; image OCR is usually billed per image. */
      TokenUsage usage,
      BigDecimal reportedCostUsd,
      String providerRequestId,
      long latencyMs) {

    public ImageAnalysisResult {
      detections = detections == null ? List.of() : List.copyOf(detections);
    }

    /** True when the provider read no text at all in the picture. */
    public boolean textFree() {
      return detections.stream().allMatch(detection -> detection.text().isBlank());
    }
  }

  ImageAnalysisResult analyse(ImageAnalysisRequest request);
}
