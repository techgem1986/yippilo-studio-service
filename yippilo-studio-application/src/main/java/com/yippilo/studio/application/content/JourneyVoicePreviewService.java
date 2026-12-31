package com.yippilo.studio.application.content;

import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.provider.ProviderInvocationService.MediaInvocationOutcome;
import com.yippilo.studio.application.provider.ai.SpeechGenerationProvider;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.domain.content.JourneyCatalog;
import com.yippilo.studio.domain.content.SpeechVoiceCatalog;
import java.util.UUID;

/**
 * Voice samples for the guided journey's "Language & Voice" step: a short sentence spoken by the
 * chosen studio voice in the chosen language, produced by the user's routed speech provider with
 * exactly the same voice/language resolution as real narration generation ({@link
 * SpeechVoiceCatalog}). Swapping providers therefore changes the samples too.
 */
public final class JourneyVoicePreviewService {

  /** Provider-generated audio plus the identifiers that were used (safe to expose, no secrets). */
  public record VoicePreview(byte[] audio, String mimeType, String voiceId, String language) {}

  private static final String DEFAULT_LANGUAGE = "English";

  private final ProviderInvocationService invocationService;

  public JourneyVoicePreviewService(ProviderInvocationService invocationService) {
    this.invocationService = invocationService;
  }

  public VoicePreview preview(UUID actorUserId, UUID userId, String voiceId, String language) {
    OwnerGuard.requireOwner(userId, actorUserId);
    String studioVoice = SpeechVoiceCatalog.canonicalStudioVoice(voiceId);
    if (studioVoice == null) {
      throw ApplicationException.validation(
          "UNKNOWN_VOICE", "Unknown studio voice: " + (voiceId == null ? "(none)" : voiceId));
    }
    String effectiveLanguage =
        language == null || language.isBlank() ? DEFAULT_LANGUAGE : language.trim();
    String sample = JourneyCatalog.voiceSampleLine(studioVoice, effectiveLanguage);
    MediaInvocationOutcome<SpeechGenerationProvider.SpeechGenerationResult> outcome =
        invocationService.generateSpeech(
            new ProviderInvocationService.GenerateSpeechCommand(
                userId, actorUserId, sample, studioVoice, effectiveLanguage, null, null, null));
    SpeechGenerationProvider.SpeechGenerationResult result = outcome.result();
    return new VoicePreview(result.audioBytes(), result.mimeType(), studioVoice, effectiveLanguage);
  }
}
