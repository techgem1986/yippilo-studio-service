package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.domain.video.TransitionKind;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class NarrationTimelineTest {

  private static final List<TransitionKind> CUTS =
      List.of(
          TransitionKind.CUT,
          TransitionKind.CUT,
          TransitionKind.CUT,
          TransitionKind.CUT,
          TransitionKind.CUT);

  private static final List<TransitionKind> FADES =
      List.of(
          TransitionKind.FADE,
          TransitionKind.FADE,
          TransitionKind.FADE,
          TransitionKind.FADE,
          TransitionKind.FADE);

  private static BigDecimal seconds(String value) {
    return new BigDecimal(value);
  }

  private static MediaRenderer.SpeechPause pause(String start, String end) {
    return new MediaRenderer.SpeechPause(seconds(start), seconds(end));
  }

  /** Mirrors the narration of the "coffee shop" script: pauses end where the next line starts. */
  private static List<MediaRenderer.SpeechPause> narrationPauses() {
    return List.of(
        pause("6.04", "6.90"),
        pause("11.56", "12.16"),
        pause("12.66", "12.90"),
        pause("17.68", "18.58"),
        pause("22.50", "23.50"),
        pause("26.38", "26.90"),
        pause("30.44", "31.34"),
        pause("35.96", "36.24"),
        pause("40.24", "41.22"),
        pause("45.72", "46.16"));
  }

  @Test
  void snapsCutPointsToSpeechPausesAndNeverTruncatesTheVoice() {
    List<BigDecimal> planned =
        List.of(seconds("12"), seconds("11"), seconds("9"), seconds("10"), seconds("8"));

    List<BigDecimal> aligned =
        NarrationTimeline.align(planned, CUTS, seconds("50.11"), narrationPauses());

    assertThat(aligned).hasSize(5);
    assertThat(NarrationTimeline.totalDuration(aligned, CUTS)).isEqualByComparingTo("50.11");
    // Cuts move from 12/23/32/42 to the end of the pauses the narration actually has.
    assertThat(aligned.get(0)).isEqualByComparingTo("12.16");
    assertThat(aligned.get(1)).isEqualByComparingTo("11.34");
    assertThat(aligned.get(2)).isEqualByComparingTo("7.84");
    assertThat(aligned.get(3)).isEqualByComparingTo("9.88");
    assertThat(aligned.get(4)).isEqualByComparingTo("8.89");
  }

  @Test
  void compensatesCrossFadeOverlapSoTheTimelineStillMatchesTheNarration() {
    List<BigDecimal> planned =
        List.of(seconds("12"), seconds("11"), seconds("9"), seconds("10"), seconds("8"));

    List<BigDecimal> aligned =
        NarrationTimeline.align(planned, FADES, seconds("50.11"), narrationPauses());

    assertThat(NarrationTimeline.totalDuration(aligned, FADES)).isEqualByComparingTo("50.11");
    // Each scene is a little longer than the gap between cuts to pay for the 0.5s cross-fade.
    assertThat(aligned.get(0)).isEqualByComparingTo("12.16");
    assertThat(aligned.get(1)).isEqualByComparingTo("11.84");
    assertThat(aligned.get(2)).isEqualByComparingTo("8.34");
    assertThat(aligned.get(3)).isEqualByComparingTo("10.38");
    assertThat(aligned.get(4)).isEqualByComparingTo("9.39");
  }

  @Test
  void keepsAuthoredTimingWhenTheVoiceIsMuchShorterThanTheTimeline() {
    List<BigDecimal> planned = List.of(seconds("2"), seconds("2"));

    List<BigDecimal> aligned =
        NarrationTimeline.align(
            planned,
            List.of(TransitionKind.FADE, TransitionKind.CUT),
            seconds("2.0"),
            List.of(pause("0.1", "0.4")));

    assertThat(aligned).containsExactly(seconds("2.000"), seconds("2.000"));
  }

  @Test
  void ignoresSilenceOnlyNarrationInsteadOfCollapsingTheTimeline() {
    List<BigDecimal> planned = List.of(seconds("2"), seconds("2"));

    List<BigDecimal> aligned =
        NarrationTimeline.align(
            planned,
            List.of(TransitionKind.CUT, TransitionKind.CUT),
            seconds("4.0"),
            List.of(pause("0.00", "4.00")));

    assertThat(aligned).containsExactly(seconds("2.000"), seconds("2.000"));
    assertThat(
            NarrationTimeline.totalDuration(
                aligned, List.of(TransitionKind.CUT, TransitionKind.CUT)))
        .isEqualByComparingTo("4");
  }

  @Test
  void singleSceneStretchesToTheNarrationLength() {
    List<BigDecimal> aligned =
        NarrationTimeline.align(
            List.of(seconds("3")), List.of(TransitionKind.CUT), seconds("5.5"), List.of());

    assertThat(aligned).containsExactly(seconds("5.500"));
  }
}
