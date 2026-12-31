package com.yippilo.studio.domain.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.domain.content.JourneyCatalog;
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
