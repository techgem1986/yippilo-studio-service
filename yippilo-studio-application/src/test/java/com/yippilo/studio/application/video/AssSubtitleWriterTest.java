package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.domain.video.CaptionStyleCatalog;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class AssSubtitleWriterTest {

  private static final CaptionStyleCatalog.CaptionStyleSpec STYLE =
      CaptionStyleCatalog.RED_HIGHLIGHT;

  private static AssSubtitleWriter.TimedWord word(String text, String start, String end) {
    return new AssSubtitleWriter.TimedWord(text, new BigDecimal(start), new BigDecimal(end));
  }

  @Test
  void writesOneDocumentForTheWholeTimelineWithAStyleFromTheCaptionSpec() {
    List<AssSubtitleWriter.TimedCue> cues =
        List.of(
            new AssSubtitleWriter.TimedCue(
                "The station sign flickers twice",
                new BigDecimal("1.200"),
                new BigDecimal("3.000"),
                List.of(
                    word("The", "1.200", "1.400"),
                    word("station", "1.400", "1.800"),
                    word("sign", "1.800", "2.200"),
                    word("flickers", "2.200", "2.600"),
                    word("twice", "2.600", "3.000"))));

    String ass =
        AssSubtitleWriter.write(
            cues, STYLE, 1080, 1920, "The Midnight Train Home", new BigDecimal("2.000"));

    assertThat(ass)
        .contains("[Script Info]")
        .contains("PlayResX: 1080")
        .contains("PlayResY: 1920")
        .contains("[V4+ Styles]")
        // The style is burned in the face its card previews, not the generic Noto fallback.
        .contains("Style: Caption,Poppins Black,")
        // Red Highlight is a single-weight Black face: no synthetic bold on top of it.
        .contains(",&H80000000,0,0,0,0,100,100,0,0,")
        // red-highlight style colour E11D48 -> BGR &H00481DE1
        .contains("&H00481DE1")
        .contains("[Events]")
        .contains("Style: Title,")
        .contains(",Title,,0,0,0,,")
        .contains("The Midnight Train Home");
  }

  @Test
  void emitsOneEventPerActiveWordSoTheSpokenWordIsHighlighted() {
    List<AssSubtitleWriter.TimedCue> cues =
        List.of(
            new AssSubtitleWriter.TimedCue(
                "The station sign flickers twice",
                new BigDecimal("1.000"),
                new BigDecimal("3.000"),
                List.of(
                    word("The", "1.000", "1.400"),
                    word("station", "1.400", "1.800"),
                    word("sign", "1.800", "2.200"),
                    word("flickers", "2.200", "2.600"),
                    word("twice", "2.600", "3.000"))));

    String ass = AssSubtitleWriter.write(cues, STYLE, 1080, 1920, null, null);

    // Five words -> five Dialogue events over 1.0-3.0 s.
    assertThat(ass.split("Dialogue: 0,", -1).length - 1).isEqualTo(5);
    assertThat(ass).contains("0:00:01.00,0:00:01.40");
    assertThat(ass).contains("{\\1c&H481DE1&}The{\\1c&HFFFFFF&}");
    assertThat(ass).contains("{\\1c&H481DE1&}station{\\1c&HFFFFFF&}");
    assertThat(ass).contains("0:00:02.60,0:00:03.00");
  }

  @Test
  void startsTheOpeningTitleAfterTheBrandedWelcomeFrame() {
    String ass =
        AssSubtitleWriter.write(
            List.of(
                new AssSubtitleWriter.TimedCue(
                    "The station sign flickers twice",
                    new BigDecimal("2.400"),
                    new BigDecimal("4.000"),
                    List.of(word("The", "2.400", "2.600")))),
            STYLE,
            1080,
            1920,
            "The Midnight Train Home",
            new BigDecimal("2.000"),
            new BigDecimal("4.000"));

    // The title card starts with the first scene, not on top of the 0-2 s brand welcome frame.
    assertThat(ass).contains("Dialogue: 0,0:00:02.00,0:00:04.00,Title,");
    assertThat(ass).doesNotContain("Dialogue: 0,0:00:00.00,0:00:02.00,Title,");
  }

  @Test
  void escapesBracesBackslashesAndLineBreaksSoUserTextCannotBreakTheAssSyntax() {
    String ass =
        AssSubtitleWriter.write(
            List.of(
                new AssSubtitleWriter.TimedCue(
                    "a {b} \\N c\nd", new BigDecimal("0"), new BigDecimal("1"), List.of())),
            STYLE,
            720,
            1280,
            null,
            null);

    assertThat(ass).contains("a (b) /N c d");
    assertThat(ass).doesNotContain("{b}");
    assertThat(ass).doesNotContain("\\N c");
  }

  @Test
  void formatsAssHeadingTimesInCentiseconds() {
    assertThat(AssSubtitleWriter.assTime(new BigDecimal("0"))).isEqualTo("0:00:00.00");
    assertThat(AssSubtitleWriter.assTime(new BigDecimal("75.5"))).isEqualTo("0:01:15.50");
    assertThat(AssSubtitleWriter.assTime(new BigDecimal("3661.25"))).isEqualTo("1:01:01.25");
  }

  @Test
  void choosesTheBundledNotoFamilyForTheScriptOfTheCaption() {
    // Devanagari (Hindi) and Japanese (kana/kanji) captions use the matching bundled family.
    String devanagari =
        AssSubtitleWriter.write(
            List.of(
                new AssSubtitleWriter.TimedCue(
                    "यह कहानी शुरू होती है", new BigDecimal("0"), new BigDecimal("2"), List.of())),
            STYLE,
            1080,
            1920,
            null,
            null);
    assertThat(devanagari).contains("Noto Sans Devanagari");

    String japanese =
        AssSubtitleWriter.write(
            List.of(
                new AssSubtitleWriter.TimedCue(
                    "駅の看板が", new BigDecimal("0"), new BigDecimal("2"), List.of())),
            STYLE,
            1080,
            1920,
            null,
            null);
    assertThat(japanese).contains("Noto Sans JP");
  }

  @Test
  void materialisesTheBundledFontsForLibass() throws Exception {
    java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("caption-fonts-test");
    try {
      assertThat(CaptionFonts.materialize(dir)).isEqualTo(dir);
      assertThat(java.nio.file.Files.list(dir).map(p -> p.getFileName().toString()).toList())
          .contains(
              "NotoSans-Regular.ttf",
              "NotoSansDevanagari-Regular.ttf",
              "NotoSansJP-Regular.ttf",
              "Poppins-Black.ttf",
              "Montserrat-Black.ttf",
              "DMSans-Black.ttf",
              "Oswald-Bold.ttf",
              "CormorantGaramond-SemiBold.ttf",
              "PressStart2P-Regular.ttf",
              "LuckiestGuy-Regular.ttf",
              "Inter-Regular.ttf",
              "Inter-ExtraBold.ttf",
              "Gelasio-Regular.ttf");
    } finally {
      try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.walk(dir)) {
        paths
            .sorted(java.util.Comparator.reverseOrder())
            .forEach(path -> {
              try {
                java.nio.file.Files.deleteIfExists(path);
              } catch (java.io.IOException ignored) {
                // Best-effort cleanup.
              }
            });
      }
    }
  }
}
