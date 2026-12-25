package com.yippilo.studio.application.provider.ai;

/** Video clip generation capability port (SRS §5.4). */
public interface VideoGenerationProvider {

  record VideoGenerationRequest(
      CredentialContext context,
      String externalModelId,
      String prompt,
      int durationSeconds,
      String aspectRatio,
      String requestId) {}

  record VideoGenerationResult(
      byte[] videoBytes,
      String mimeType,
      Integer durationSeconds,
      TokenUsage usage,
      String providerRequestId,
      long latencyMs) {}

  VideoGenerationResult generate(VideoGenerationRequest request);
}
