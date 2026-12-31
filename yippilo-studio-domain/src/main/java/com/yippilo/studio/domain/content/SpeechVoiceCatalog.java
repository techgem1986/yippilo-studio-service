package com.yippilo.studio.domain.content;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Maps the studio's provider-agnostic voice presets ({@link JourneyCatalog#voices()}) onto the
 * concrete voice identifiers a speech provider expects.
 *
 * <p>This is the single seam between the studio voices a creator picks and the model provider that
 * speaks them: each provider has one row of mappings here, and everything else (journey UI, series
 * storage, narration generation) only ever deals with studio voice ids. Moving from ElevenLabs to
 * another provider, or adding a new one, means adding a column of voice ids (and, for providers
 * that encode the voice in the model id such as Deepgram Aura, the model override) in this file —
 * no changes to the workflow, media service or API.
 */
public final class SpeechVoiceCatalog {

  private SpeechVoiceCatalog() {}

  public static final String PROVIDER_ELEVENLABS = "elevenlabs";
  public static final String PROVIDER_DEEPGRAM = "deepgram";

  /**
   * Provider-specific target for a studio voice. Either a voice id to send to the provider ({@code
   * voice}) or a model id that already selects the voice ({@code modelOverride}); both null means
   * "no mapping for this provider" and the routed model's own default voice is used.
   */
  public record Selection(String voice, String modelOverride) {

    public static final Selection NONE = new Selection(null, null);

    public boolean isEmpty() {
      return voice == null && modelOverride == null;
    }
  }

  /**
   * ElevenLabs public default voices (the voice id goes into {@code
   * /v1/text-to-speech/{voice_id}}); a multilingual model speaks the script's language.
   */
  private static final Map<String, String> ELEVENLABS_VOICES =
      Map.ofEntries(
          Map.entry("adam", "pNInz6obpgDQGcFmaJgB"),
          Map.entry("brittney", "EXAVITQu4vr4xnSDxMaL"),
          Map.entry("jonah", "TxGEqnHWrfWFTfGW9XjX"),
          Map.entry("hope", "MF3mGyEYCl7XYWbV9V6O"),
          Map.entry("jamal", "ErXwobaYiN019PkySvjV"),
          Map.entry("zara", "cgSgspJ2msm6clMCkdW9"),
          Map.entry("peter", "onwK4e9ZLuTAKqWW03F9"),
          Map.entry("jessica", "Xb7hH8MSUJpSbSDYk0k2"),
          Map.entry("james", "VR6AewLTigWG4xSOukaG"),
          Map.entry("nora", "pMsXgVXv3BLzUgSXRplE"),
          Map.entry("eli", "yoZ06aMxZJJ28mfd3POQ"),
          Map.entry("maya", "AZnzlk1XvdvUeBnXmlld"));

  /**
   * Deepgram Aura encodes the voice (and language) in the model id sent to {@code /speak?model=},
   * so the mapping overrides the model instead of passing a voice. Only English voices are mapped;
   * {@code maya} has no Aura counterpart and falls back to the routed model.
   */
  private static final Map<String, String> DEEPGRAM_MODELS =
      Map.ofEntries(
          Map.entry("adam", "aura-orion-en"),
          Map.entry("jonah", "aura-arcas-en"),
          Map.entry("jamal", "aura-perseus-en"),
          Map.entry("peter", "aura-angus-en"),
          Map.entry("james", "aura-orpheus-en"),
          Map.entry("eli", "aura-helios-en"),
          Map.entry("brittney", "aura-asteria-en"),
          Map.entry("hope", "aura-luna-en"),
          Map.entry("zara", "aura-stella-en"),
          Map.entry("jessica", "aura-athena-en"),
          Map.entry("nora", "aura-hera-en"));

  /** Studio language labels (or codes) → ISO 639-1 code passed to providers. */
  private static final Map<String, String> LANGUAGE_CODES =
      Map.of(
          "english", "en",
          "spanish", "es",
          "german", "de",
          "french", "fr",
          "hindi", "hi",
          "portuguese", "pt",
          "japanese", "ja");

  /** True when the value is one of the studio voice presets (for example {@code zara}). */
  public static boolean isStudioVoice(String value) {
    return JourneyCatalog.voice(value).isPresent();
  }

  /** Canonical studio voice id for a case-insensitive match, or null when unknown. */
  public static String canonicalStudioVoice(String value) {
    return JourneyCatalog.voice(value).map(JourneyCatalog.Voice::id).orElse(null);
  }

  /**
   * Resolves the provider-specific target for a studio voice.
   *
   * @param providerCode adapter code (for example {@code elevenlabs}, {@code deepgram})
   * @param studioVoice studio voice id; anything else resolves to {@link Selection#NONE}
   * @param language studio language label or code (used for providers whose voices are per
   *     language, such as Deepgram Aura)
   */
  public static Selection resolve(String providerCode, String studioVoiceId, String language) {
    String studioVoice = canonicalStudioVoice(studioVoiceId);
    if (studioVoice == null || providerCode == null || providerCode.isBlank()) {
      return Selection.NONE;
    }
    String provider = providerCode.trim().toLowerCase(Locale.ROOT);
    if (PROVIDER_ELEVENLABS.equals(provider)) {
      String voice = ELEVENLABS_VOICES.get(studioVoice);
      return voice == null ? Selection.NONE : new Selection(voice, null);
    }
    if (PROVIDER_DEEPGRAM.equals(provider)) {
      String languageCode = languageCode(language).orElse("en");
      if (!"en".equals(languageCode)) {
        return Selection.NONE;
      }
      String model = DEEPGRAM_MODELS.get(studioVoice);
      return model == null ? Selection.NONE : new Selection(null, model);
    }
    return Selection.NONE;
  }

  /** ISO 639-1 language code for a studio language label (or an already-short code). */
  public static Optional<String> languageCode(String language) {
    if (language == null || language.isBlank()) {
      return Optional.empty();
    }
    String value = language.trim().toLowerCase(Locale.ROOT);
    if (value.length() == 2) {
      return Optional.of(value);
    }
    String mapped = LANGUAGE_CODES.get(value);
    if (mapped != null) {
      return Optional.of(mapped);
    }
    for (Map.Entry<String, String> entry : LANGUAGE_CODES.entrySet()) {
      if (value.startsWith(entry.getKey())) {
        return Optional.of(entry.getValue());
      }
    }
    return Optional.of(value.substring(0, 2));
  }
}
