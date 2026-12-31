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

  /** Word-level timing measured in the described audio (milliseconds from the start). */
  record WordTiming(String word, int startMs, int endMs) {}

  record TranscriptionResult(
      String transcript,
      String language,
      java.util.List<TranscriptionSegment> segments,
      TokenUsage usage,
      String providerRequestId,
      long latencyMs,
      java.util.List<WordTiming> words) {

    public TranscriptionResult {
      segments = segments == null ? java.util.List.of() : java.util.List.copyOf(segments);
      words = words == null ? java.util.List.of() : java.util.List.copyOf(words);
    }

    /** Result without word timestamps (providers that do not report them). */
    public TranscriptionResult(
        String transcript,
        String language,
        java.util.List<TranscriptionSegment> segments,
        TokenUsage usage,
        String providerRequestId,
        long latencyMs) {
      this(
          transcript, language, segments, usage, providerRequestId, latencyMs, java.util.List.of());
    }
  }

  TranscriptionResult transcribe(TranscriptionRequest request);
}
