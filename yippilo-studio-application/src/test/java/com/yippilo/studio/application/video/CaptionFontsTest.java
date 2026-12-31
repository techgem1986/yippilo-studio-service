package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.domain.video.CaptionStyleCatalog;
import com.yippilo.studio.domain.video.CaptionStyleCatalog.Typeface;
import java.awt.Font;
import org.junit.jupiter.api.Test;

/** The burned-in captions must use the typeface the journey's style cards preview. */
class CaptionFontsTest {

  @Test
  void resolvesEveryCaptionTypefaceToItsBundledFace() {
    for (Typeface typeface : Typeface.values()) {
      assertThat(CaptionFonts.familyFor("Sample caption", typeface))
          .as(typeface.name())
          .isEqualTo(typeface.familyName());
    }
  }

  @Test
  void fallsBackToNotoForScriptsTheDisplayFaceCannotDraw() {
    assertThat(CaptionFonts.familyFor("यह कहानी शुरू होती है", Typeface.POPPINS_BLACK))
        .isEqualTo("Noto Sans Devanagari");
    assertThat(CaptionFonts.familyFor("駅の看板が", Typeface.LUCKIEST_GUY)).isEqualTo("Noto Sans JP");
  }

  @Test
  void drawsEachStyleInItsOwnFaceAndNeverEmboldensASingleWeightFace() {
    for (CaptionStyleCatalog.CaptionStyleSpec style : CaptionStyleCatalog.styles()) {
      assertThat(CaptionFonts.familyFor("Stop scrolling", style.typeface()))
          .as(style.id())
          .isEqualTo(style.typeface().familyName());
      Font font =
          CaptionFonts.awtFont(
              "Stop scrolling", style.typeface(), style.bold(), style.italic(), 64);
      assertThat(font.getFamily()).as(style.id()).isEqualTo(style.typeface().familyName());
      // The one file already carries the weight, so AWT must not derive a second bold on top.
      assertThat(font.getStyle() & Font.BOLD).as(style.id()).isZero();
    }
  }

  @Test
  void onlyNotoSansShipsABoldCompanionToEmbolden() {
    assertThat(CaptionFonts.hasBoldFace(Typeface.SANS)).isTrue();
    for (Typeface typeface : Typeface.values()) {
      if (typeface != Typeface.SANS) {
        assertThat(CaptionFonts.hasBoldFace(typeface)).as(typeface.name()).isFalse();
      }
    }
  }
}
