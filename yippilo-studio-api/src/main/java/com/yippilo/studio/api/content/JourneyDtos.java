package com.yippilo.studio.api.content;

import com.yippilo.studio.application.content.port.ArtStylePreviewLibrary;
import com.yippilo.studio.domain.content.JourneyCatalog;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Predefined presets for the guided "Create a video" journey. Served by {@code GET
 * /api/v1/journey/options} so the studio UI does not keep its own copy of the lists in HTTP mode; a
 * series stores only the chosen ids.
 */
public final class JourneyDtos {

  private JourneyDtos() {}

  public record JourneyNiche(
      String id, String name, String description, String tone, String audience) {

    static JourneyNiche from(JourneyCatalog.Niche niche) {
      return new JourneyNiche(
          niche.id(), niche.name(), niche.description(), niche.tone(), niche.audience());
    }
  }

  public record JourneyLanguage(String code, String label, String flag, String speech) {

    static JourneyLanguage from(JourneyCatalog.Language language) {
      return new JourneyLanguage(
          language.code(), language.label(), language.flag(), language.speech());
    }
  }

  public record JourneyVoice(String id, String name, String gender, String style) {

    static JourneyVoice from(JourneyCatalog.Voice voice) {
      return new JourneyVoice(voice.id(), voice.name(), voice.gender(), voice.style());
    }
  }

  public record JourneyMusicPreset(String id, String name, String description) {

    static JourneyMusicPreset from(JourneyCatalog.MusicPreset preset) {
      return new JourneyMusicPreset(preset.id(), preset.name(), preset.description());
    }
  }

  public record JourneyArtStyle(String id, String name, String promptHint, String previewUrl) {

    /**
     * {@code previewUrl} is versioned by the image content ({@code ?v=<crc32>}): the thumbnail
     * endpoint is cacheable for a week, so a bundled image that changes must get a new URL or
     * browsers keep showing the old render.
     */
    static JourneyArtStyle from(JourneyCatalog.ArtStyle style, ArtStylePreviewLibrary previews) {
      String version =
          previews
              .find(style.id())
              .map(preview -> Long.toHexString(crc32(preview.image())))
              .orElse(null);
      String url = "/api/v1/journey/art-styles/" + style.id() + "/preview";
      return new JourneyArtStyle(
          style.id(),
          style.name(),
          style.promptHint(),
          version == null ? url : url + "?v=" + version);
    }

    private static long crc32(byte[] image) {
      CRC32 checksum = new CRC32();
      checksum.update(image, 0, image.length);
      return checksum.getValue();
    }
  }

  public record JourneyCaptionStyle(String id, String name, boolean wordByWord) {

    static JourneyCaptionStyle from(JourneyCatalog.CaptionStyle style) {
      return new JourneyCaptionStyle(style.id(), style.name(), style.wordByWord());
    }
  }

  public record JourneyVisualEffect(String id, String name, String description) {

    static JourneyVisualEffect from(JourneyCatalog.VisualEffect effect) {
      return new JourneyVisualEffect(effect.id(), effect.name(), effect.description());
    }
  }

  public record JourneyDuration(String id, String label, int targetSeconds) {

    static JourneyDuration from(JourneyCatalog.Duration duration) {
      return new JourneyDuration(duration.id(), duration.label(), duration.targetSeconds());
    }
  }

  public record VoicePreviewRequest(
      /** Studio language label or code (for example {@code Spanish} / {@code es}). */
      String language) {}

  public record JourneyOptions(
      List<JourneyNiche> niches,
      List<JourneyLanguage> languages,
      List<JourneyVoice> voices,
      List<JourneyMusicPreset> musicPresets,
      List<JourneyArtStyle> artStyles,
      List<JourneyCaptionStyle> captionStyles,
      List<JourneyVisualEffect> visualEffects,
      List<JourneyDuration> durations) {

    public static JourneyOptions fromCatalog(ArtStylePreviewLibrary previews) {
      return new JourneyOptions(
          JourneyCatalog.niches().stream().map(JourneyNiche::from).toList(),
          JourneyCatalog.languages().stream().map(JourneyLanguage::from).toList(),
          JourneyCatalog.voices().stream().map(JourneyVoice::from).toList(),
          JourneyCatalog.musicPresets().stream().map(JourneyMusicPreset::from).toList(),
          JourneyCatalog.artStyles().stream()
              .map(style -> JourneyArtStyle.from(style, previews))
              .toList(),
          JourneyCatalog.captionStyles().stream().map(JourneyCaptionStyle::from).toList(),
          JourneyCatalog.visualEffects().stream().map(JourneyVisualEffect::from).toList(),
          JourneyCatalog.durations().stream().map(JourneyDuration::from).toList());
    }
  }
}
