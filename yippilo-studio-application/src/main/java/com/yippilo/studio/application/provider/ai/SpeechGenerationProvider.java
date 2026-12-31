package com.yippilo.studio.application.provider.ai;

/** Speech (narration) generation capability port (SRS §5.4). */
public interface SpeechGenerationProvider {

  record SpeechGenerationRequest(
      CredentialContext context,
      String externalModelId,
      String text,
      String voice,
      /** ISO 639-1 language code for the narration script, or null when the provider decides. */
      String languageCode,
      String requestId) {}

  record SpeechGenerationResult(
      byte[] audioBytes,
      String mimeType,
      TokenUsage usage,
      String providerRequestId,
      long latencyMs) {}

  SpeechGenerationResult generate(SpeechGenerationRequest request);
}
