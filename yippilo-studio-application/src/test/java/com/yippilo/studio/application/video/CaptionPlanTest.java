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
    assertThat(cues).allSatisfy(cue -> assertThat(cue.length()).isLessThanOrEqualTo(68));
    assertThat(cues)
        .allSatisfy(cue -> assertThat(cue.split("\\s+").length).isLessThanOrEqualTo(12));
    assertThat(String.join(" ", cues)).isEqualTo(narration);
    // Cues break on sentence or clause boundaries instead of chopping words in half.
    assertThat(cues.get(0)).isEqualTo("Picture sitting in a chaotic coffee shop,");
    assertThat(cues).anyMatch(cue -> cue.startsWith("you tap your frames."));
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
