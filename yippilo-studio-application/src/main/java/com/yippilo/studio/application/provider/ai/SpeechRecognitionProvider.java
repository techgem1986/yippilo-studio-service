package com.yippilo.studio.application.provider.ai;

/** Speech recognition / transcription capability port (SRS §5.4, FR-MEDIA-007). */
public interface SpeechRecognitionProvider {

  record TranscriptionRequest(
      CredentialContext context,
      String externalModelId,
      byte[] audioBytes,
      String mimeType,
      String language,
      String requestId) {}

  record TranscriptionSegment(int startMs, int endMs, String text) {}

  record TranscriptionResult(
      String transcript,
      String language,
      java.util.List<TranscriptionSegment> segments,
      TokenUsage usage,
      String providerRequestId,
      long latencyMs) {}

  TranscriptionResult transcribe(TranscriptionRequest request);
}
