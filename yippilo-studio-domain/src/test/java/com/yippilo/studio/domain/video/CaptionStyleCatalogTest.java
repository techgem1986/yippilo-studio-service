package com.yippilo.studio.domain.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.domain.content.JourneyCatalog;
import com.yippilo.studio.domain.video.CaptionStyleCatalog.Family;
import com.yippilo.studio.domain.video.CaptionStyleCatalog.Typeface;
import java.util.List;
import org.junit.jupiter.api.Test;

class CaptionStyleCatalogTest {

  @Test
  void definesARenderSpecForEveryJourneyCaptionStyle() {
    List<String> journeyIds =
        JourneyCatalog.captionStyles().stream().map(JourneyCatalog.CaptionStyle::id).toList();
    List<String> specIds = CaptionStyleCatalog.styles().stream().map(s -> s.id()).toList();
    assertThat(specIds).containsExactlyElementsOf(journeyIds);
    List<String> journeyNames =
        JourneyCatalog.captionStyles().stream().map(JourneyCatalog.CaptionStyle::name).toList();
    assertThat(CaptionStyleCatalog.styles().stream().map(s -> s.name()).toList())
        .containsExactlyElementsOf(journeyNames);

    // The timing mode of every named style matches the journey catalogue's word-by-word flag.
    for (JourneyCatalog.CaptionStyle style : JourneyCatalog.captionStyles()) {
      CaptionStyleCatalog.CaptionStyleSpec spec =
          CaptionStyleCatalog.find(style.id()).orElseThrow();
      assertThat(spec.wordByWord()).as(style.id()).isEqualTo(style.wordByWord());
    }
  }

  @Test
  void burnsEveryStyleInTheFaceItsCardPreviews() {
    assertThat(CaptionStyleCatalog.BOLD_STROKE.typeface().familyName()).isEqualTo("Poppins Black");
    assertThat(CaptionStyleCatalog.RED_HIGHLIGHT.typeface().familyName())
        .isEqualTo("Poppins Black");
    assertThat(CaptionStyleCatalog.SLEEK.typeface().familyName()).isEqualTo("Montserrat Black");
    assertThat(CaptionStyleCatalog.KARAOKE.typeface().familyName()).isEqualTo("DM Sans Black");
    assertThat(CaptionStyleCatalog.MAJESTIC.typeface().familyName()).isEqualTo("Oswald");
    assertThat(CaptionStyleCatalog.BEAST.typeface().familyName()).isEqualTo("Luckiest Guy");
    assertThat(CaptionStyleCatalog.CLASSIC.typeface().familyName()).isEqualTo("Gelasio");
    assertThat(CaptionStyleCatalog.MINIMAL.typeface().familyName()).isEqualTo("Inter");
    assertThat(CaptionStyleCatalog.SHADOW_POP.typeface().familyName()).isEqualTo("Inter ExtraBold");
    assertThat(CaptionStyleCatalog.ELEGANT.typeface().familyName())
        .isEqualTo("Cormorant Garamond SemiBold");
    assertThat(CaptionStyleCatalog.PIXEL.typeface().familyName()).isEqualTo("Press Start 2P");
    assertThat(CaptionStyleCatalog.CLARITY.typeface().familyName()).isEqualTo("Inter ExtraBold");

    // The unnamed fallback look keeps Noto Sans, and `family` follows the typeface's class.
    assertThat(CaptionStyleCatalog.DEFAULT_BLOCK.typeface()).isEqualTo(Typeface.SANS);
    assertThat(CaptionStyleCatalog.DEFAULT_BLOCK.family()).isEqualTo(Family.SANS);
    assertThat(CaptionStyleCatalog.ELEGANT.family()).isEqualTo(Family.SERIF);
    // The display faces are upright: only the style flags may slant or embolden a caption.
    assertThat(CaptionStyleCatalog.MAJESTIC.italic()).isFalse();
    assertThat(CaptionStyleCatalog.BEAST.italic()).isFalse();
  }

  @Test
  void resolvesNamedStylesCaseInsensitivelyAndFallsBackToTheSubtitleStyleLook() {
    assertThat(CaptionStyleCatalog.resolve("KARAOKE", SubtitleStyle.CAPTION_BLOCK).id())
        .isEqualTo("karaoke");
    assertThat(
            CaptionStyleCatalog.resolve("bold-stroke", SubtitleStyle.CAPTION_BLOCK).strokeColor())
        .isNotNull();
    assertThat(CaptionStyleCatalog.resolve("not-a-style", SubtitleStyle.WORD_BY_WORD))
        .isEqualTo(CaptionStyleCatalog.DEFAULT_WORD_BY_WORD);
    assertThat(CaptionStyleCatalog.resolve(null, SubtitleStyle.CAPTION_BLOCK))
        .isEqualTo(CaptionStyleCatalog.DEFAULT_BLOCK);
    assertThat(CaptionStyleCatalog.isKnown("Karaoke")).isTrue();
    assertThat(CaptionStyleCatalog.isKnown("nope")).isFalse();
  }
}
