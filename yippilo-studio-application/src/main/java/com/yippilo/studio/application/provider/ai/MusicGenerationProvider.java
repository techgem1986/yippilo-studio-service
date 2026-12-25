package com.yippilo.studio.application.provider.ai;

/** Background music generation capability port (SRS §5.4, FR-MEDIA-006). */
public interface MusicGenerationProvider {

  record MusicGenerationRequest(
      CredentialContext context,
      String externalModelId,
      String prompt,
      int durationSeconds,
      String requestId) {}

  record MusicGenerationResult(
      byte[] audioBytes,
      String mimeType,
      Integer durationSeconds,
      TokenUsage usage,
      String providerRequestId,
      long latencyMs) {}

  MusicGenerationResult generate(MusicGenerationRequest request);
}
