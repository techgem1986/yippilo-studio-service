package com.yippilo.studio.application.provider.ai;

/** Image generation capability port (SRS §5.4). */
public interface ImageGenerationProvider {

  record ImageGenerationRequest(
      CredentialContext context,
      String externalModelId,
      String prompt,
      int width,
      int height,
      String requestId) {}

  record ImageGenerationResult(
      byte[] imageBytes,
      String mimeType,
      Integer width,
      Integer height,
      TokenUsage usage,
      String providerRequestId,
      long latencyMs) {}

  ImageGenerationResult generate(ImageGenerationRequest request);
}
