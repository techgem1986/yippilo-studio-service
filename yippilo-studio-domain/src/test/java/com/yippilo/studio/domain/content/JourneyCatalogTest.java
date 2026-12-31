package com.yippilo.studio.domain.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class JourneyCatalogTest {

  @Test
  void exposesEveryJourneyPresetList() {
    assertThat(JourneyCatalog.niches()).hasSize(13);
    assertThat(JourneyCatalog.languages()).hasSize(7);
    assertThat(JourneyCatalog.voices()).hasSize(12);
    assertThat(JourneyCatalog.musicPresets()).hasSize(8);
    assertThat(JourneyCatalog.artStyles()).hasSize(14);
    assertThat(JourneyCatalog.artStyles().stream().map(JourneyCatalog.ArtStyle::name).toList())
        .containsExactly(
            "Comic",
            "Creepy Comic",
            "Modern Cartoon",
            "Disney",
            "Mythology",
            "Pixel Art",
            "Ghibli",
            "Anime",
            "Painting",
            "Dark Fantasy",
            "Lego",
            "Polaroid",
            "Realism",
            "Fantastic");
    assertThat(JourneyCatalog.captionStyles()).hasSize(12);
    assertThat(
            JourneyCatalog.captionStyles().stream().map(JourneyCatalog.CaptionStyle::name).toList())
        .containsExactly(
            "Bold Stroke",
            "Red Highlight",
            "Sleek",
            "Karaoke",
            "Majestic",
            "Beast",
            "Classic",
            "Minimal",
            "Shadow Pop",
            "Elegant",
            "Pixel",
            "Clarity");
    assertThat(JourneyCatalog.niche("school-gossip"))
        .get()
        .extracting(JourneyCatalog.Niche::name)
        .isEqualTo("School gossip");
    assertThat(JourneyCatalog.visualEffects()).hasSize(2);
    assertThat(JourneyCatalog.durations()).hasSize(4);

    assertThat(JourneyCatalog.niche("scary-stories"))
        .get()
        .extracting(JourneyCatalog.Niche::name)
        .isEqualTo("Scary stories");
    assertThat(JourneyCatalog.voice("zara"))
        .get()
        .extracting(JourneyCatalog.Voice::gender)
        .isEqualTo("Female");
    assertThat(JourneyCatalog.musicPreset("CREEPY-MELODY")).isPresent();
    assertThat(JourneyCatalog.captionStyle("karaoke"))
        .get()
        .extracting(JourneyCatalog.CaptionStyle::wordByWord)
        .isEqualTo(true);
    assertThat(JourneyCatalog.artStyleByNameOrId("Creepy Comic")).isPresent();
    assertThat(JourneyCatalog.artStyleByNameOrId("comic")).isPresent();
    assertThat(JourneyCatalog.artStyleByNameOrId("Something else")).isEmpty();
  }

  @Test
  void buildsTheStyleHintFromArtStyleAndEffects() {
    // The glitch effect is applied by the renderer, not baked into the image prompt: asking the
    // image model for glitches produced red/cyan fringing that stayed for the whole shot.
    assertThat(JourneyCatalog.styleHint("Creepy Comic", List.of("GLITCH")))
        .isEqualTo(
            "creepy comic illustration, heavy shadows, desaturated palette, unsettling mood,"
                + " clearly lit subject, readable on a small screen");
    assertThat(JourneyCatalog.styleHint("Cinematic", List.of())).isEqualTo("Cinematic");
    assertThat(JourneyCatalog.styleHint("", List.of("GLITCH"))).isEmpty();
    assertThat(JourneyCatalog.animatedHook(List.of("GLITCH", "ANIMATED_HOOK"))).isTrue();
    assertThat(JourneyCatalog.animatedHook(List.of("GLITCH"))).isFalse();
  }

  @Test
  void spellsOutSelectedMusicPresetsInTheMusicPrompt() {
    assertThat(JourneyCatalog.musicPrompt("Midnight tales", List.of()))
        .isEqualTo("Background music bed for a short-form social video: Midnight tales");
    assertThat(
            JourneyCatalog.musicPrompt("Midnight tales", List.of("creepy-melody", "horror-piano")))
        .isEqualTo(
            "Background music bed for a short-form social video: Midnight tales | music presets:"
                + " Creepy melody (Haunting and unsettling melody) or Horror piano (Dark and"
                + " chilling piano keys)");
  }

  @Test
  void buildsVoiceSampleLinesPerLanguage() {
    assertThat(JourneyCatalog.voiceSampleLine("zara", "English")).contains("Hi, I'm Zara");
    assertThat(JourneyCatalog.voiceSampleLine("adam", "Spanish")).contains("Hola, soy Adam");
    assertThat(JourneyCatalog.voiceSampleLine("zara", "es")).contains("Hola, soy Zara");
    assertThat(JourneyCatalog.voiceSampleLine("zara", "Klingon")).contains("Hi, I'm Zara");
  }

  @Test
  void rejectsUnknownPresetIds() {
    assertThat(JourneyCatalog.knownMusicPresets(List.of("Creepy-Melody", "creepy-melody"), "music"))
        .containsExactly("creepy-melody");
    assertThat(JourneyCatalog.knownVisualEffects(List.of("glitch"), "effects"))
        .containsExactly("GLITCH");
    assertThat(JourneyCatalog.knownCaptionStyle("  ")).isEmpty();
    assertThat(JourneyCatalog.knownCaptionStyle("KARAOKE")).isEqualTo("karaoke");

    assertThatThrownBy(() -> JourneyCatalog.knownMusicPresets(List.of("nope"), "backgroundMusic"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("backgroundMusic");
    assertThatThrownBy(() -> JourneyCatalog.knownVisualEffects(List.of("nope"), "visualEffects"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("visualEffects");
    assertThatThrownBy(() -> JourneyCatalog.knownCaptionStyle("nope"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("captionStyle");
  }
}
