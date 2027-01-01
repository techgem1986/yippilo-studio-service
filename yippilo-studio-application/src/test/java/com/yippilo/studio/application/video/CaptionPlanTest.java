package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class CaptionPlanTest {

  @Test
  void splitsLongNarrationIntoShortCueTextsWithoutDroppingWords() {
    String narration =
        "Picture sitting in a chaotic coffee shop, staring at a whiteboard full of messy project"
            + " notes after a client sync. Instead of typing them out or taking a blurry snapshot,"
            + " you tap your frames.";

    List<String> cues = CaptionPlan.split(narration);

    assertThat(cues).hasSizeGreaterThan(3);
    // 2–5 word cues of at most 34 characters, never ellipsized, no word dropped.
    assertThat(cues).allSatisfy(cue -> assertThat(cue.length()).isLessThanOrEqualTo(34));
    assertThat(cues).allSatisfy(cue -> assertThat(cue.split("\\s+").length).isLessThanOrEqualTo(5));
    assertThat(String.join(" ", cues)).isEqualTo(narration);
    assertThat(cues).allSatisfy(cue -> assertThat(cue).doesNotContain("…"));
    // Cues break on sentence or clause boundaries instead of chopping words in half.
    assertThat(cues.get(0)).isEqualTo("Picture sitting in a chaotic");
    assertThat(cues).anyMatch(cue -> cue.startsWith("coffee shop,"));
    assertThat(cues).anyMatch(cue -> cue.startsWith("you tap your frames."));
  }

  @Test
  void neverEllipsizesACueThatWouldNotFitTheFrameAndSplitsItInstead() {
    // The four lines the review found truncated in the rendered videos.
    List<String> lines =
        List.of(
            "revealing smooth, flowing curtains of light and shadow above the sleeping town",
            "you've never seen anything like the way the station lights flicker at midnight",
            "the reality of his curse was never written down in any ancient history book",
            "from ancient history to modern retellings, the story keeps changing every century");
    // A strict fit check that only allows cues of 40 characters mimics a narrow caption font.
    CaptionPlan.FitCheck fit = text -> text.length() <= 40;
    for (String line : lines) {
      List<String> cues = CaptionPlan.split(line, fit);
      assertThat(String.join(" ", cues))
          .as("no word is dropped or marked with an ellipsis")
          .isEqualTo(line);
      assertThat(cues).allSatisfy(cue -> assertThat(cue).doesNotContain("…"));
      assertThat(cues).allSatisfy(cue -> assertThat(fit.fits(cue)).isTrue());
    }
  }

  @Test
  void sizesCuesByTheRenderedFitCheckRatherThanCharacters() {
    CaptionPlan.FitCheck tiny = text -> text.split("\\s+").length <= 2;
    List<String> cues = CaptionPlan.split("one two three four five six", tiny);
    assertThat(cues).containsExactly("one two", "three four", "five six");
  }

  @Test
  void wordByWordCuesShowOneWordAtATimeOnItsMeasuredStart() {
    List<CaptionPlan.Cue> cues =
        CaptionPlan.wordCues(
            "The station sign flickers twice.",
            new BigDecimal("4.000"),
            List.of(
                new BigDecimal("0.200"),
                new BigDecimal("0.500"),
                new BigDecimal("1.100"),
                new BigDecimal("1.400"),
                new BigDecimal("2.600")));

    assertThat(cues).hasSize(5);
    assertThat(cues.get(0).text()).isEqualTo("The");
    assertThat(cues.get(0).startSeconds()).isEqualByComparingTo("0.200");
    assertThat(cues.get(0).endSeconds()).isEqualByComparingTo("0.500");
    assertThat(cues.get(4).text()).isEqualTo("twice.");
    assertThat(cues.get(4).startSeconds()).isEqualByComparingTo("2.600");
    // The last word is held for the bounded reading time after it is spoken, not until the
    // (transition-extended) scene end: 2.600 + 1.000 = 3.600, inside the 4.000 s scene.
    assertThat(cues.get(4).endSeconds()).isEqualByComparingTo("3.600");
  }

  @Test
  void cueWindowsStartOnTheFirstSpokenWordWhenWordTimingsAreGiven() {
    String narration = "The station sign flickers twice. Nobody looks up.";
    List<BigDecimal> wordStarts =
        List.of(
            new BigDecimal("0.400"),
            new BigDecimal("0.900"),
            new BigDecimal("1.350"),
            new BigDecimal("1.900"),
            new BigDecimal("3.200"),
            new BigDecimal("3.700"),
            new BigDecimal("4.100"),
            new BigDecimal("5.100"));

    List<CaptionPlan.Cue> cues =
        CaptionPlan.cues(narration, new BigDecimal("6.000"), CaptionPlan.DEFAULT_FIT, wordStarts);

    assertThat(cues).isNotEmpty();
    assertThat(cues.get(0).startSeconds()).isEqualByComparingTo("0.400");
    assertThat(cues.get(0).endSeconds())
        .isEqualByComparingTo(
            cues.size() > 1 ? cues.get(1).startSeconds() : new BigDecimal("6.000"));
    assertThat(cues.get(cues.size() - 1).endSeconds()).isEqualByComparingTo("6.000");
  }

  @Test
  void stampsCueWindowsAcrossTheSceneDuration() {
    String narration = "You say, \"Hey Meta, look at this whiteboard.\" The AI answers instantly.";

    List<CaptionPlan.Cue> cues = CaptionPlan.cues(narration, new BigDecimal("11.000"));

    assertThat(cues).isNotEmpty();
    assertThat(cues.get(0).startSeconds()).isEqualByComparingTo("0");
    assertThat(cues.get(cues.size() - 1).endSeconds()).isEqualByComparingTo("11");
    for (int index = 1; index < cues.size(); index++) {
      assertThat(cues.get(index).startSeconds())
          .isEqualByComparingTo(cues.get(index - 1).endSeconds());
      assertThat(cues.get(index).endSeconds()).isGreaterThan(cues.get(index).startSeconds());
    }
    // Longer text earns a longer window.
    if (cues.size() > 1) {
      assertThat(cues.get(0).endSeconds()).isGreaterThan(cues.get(0).startSeconds());
    }
  }

  @Test
  void endsTheLastWordTimedCueAfterABoundedReadingHoldInsteadOfAtTheSceneEnd() {
    // A three-scene timeline with cross-fades stretches each scene's duration by the fade overlap,
    // so a cue that ran to the scene end was still on screen when the next scene's first cue
    // started — the duplicated captions the Dragon review reported (REQ-VQ-05, REQ-VQ-06).
    List<BigDecimal> wordStarts =
        List.of(
            new BigDecimal("0.300"),
            new BigDecimal("0.700"),
            new BigDecimal("1.100"),
            new BigDecimal("2.000"),
            new BigDecimal("3.100"));
    List<CaptionPlan.Cue> cues =
        CaptionPlan.cues(
            "The dragon tried to breathe.",
            new BigDecimal("8.000"),
            CaptionPlan.DEFAULT_FIT,
            wordStarts);

    assertThat(cues).isNotEmpty();
    assertThat(cues.get(cues.size() - 1).endSeconds())
        .isEqualByComparingTo("4.100")
        .isLessThan(new BigDecimal("8.000"));
    // No cue of this scene may reach the next scene's first cue at 8.0 s.
    assertThat(cues)
        .allSatisfy(cue -> assertThat(cue.endSeconds()).isLessThan(new BigDecimal("8.000")));
  }

  @Test
  void keepsEveryWordOfALongPauseAndStillBoundsTheTail() {
    List<BigDecimal> wordStarts =
        List.of(
            new BigDecimal("0.200"),
            new BigDecimal("0.300"),
            new BigDecimal("0.400"),
            new BigDecimal("4.200"),
            new BigDecimal("4.600"));
    List<CaptionPlan.Cue> cues =
        CaptionPlan.cues(
            "Nothing came out at all.",
            new BigDecimal("9.000"),
            CaptionPlan.DEFAULT_FIT,
            wordStarts);

    assertThat(String.join(" ", cues.stream().map(CaptionPlan.Cue::text).toList()))
        .isEqualTo("Nothing came out at all.");
    // The 4 s pause before "at" is preserved inside the cue, and the last cue still ends one
    // bounded reading hold after the final word at 4.6 s.
    assertThat(cues.get(cues.size() - 1).endSeconds()).isEqualByComparingTo("5.600");
  }

  @Test
  void blankSubtitleYieldsNoCues() {
    assertThat(CaptionPlan.cues("   ", new BigDecimal("5"))).isEmpty();
    assertThat(CaptionPlan.cues("Hello there.", BigDecimal.ZERO)).isEmpty();
    assertThat(CaptionPlan.split(null)).isEmpty();
  }

  @Test
  void keepsDecimalNumbersIntactWhenSplittingSentences() {
    List<String> cues = CaptionPlan.split("The $400 price dropped to 399.5 dollars today.");
    assertThat(String.join(" ", cues)).isEqualTo("The $400 price dropped to 399.5 dollars today.");
  }
}
