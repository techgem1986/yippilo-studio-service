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
    // Planned cuts scale with the voice (50.11/50) and snap to the pause the narration really has.
    BigDecimal cut1 = aligned.get(0);
    BigDecimal cut2 = cut1.add(aligned.get(1));
    BigDecimal cut3 = cut2.add(aligned.get(2));
    BigDecimal cut4 = cut3.add(aligned.get(3));
    // 12.03 -> 12.16, 23.05 -> 23.50, 32.07 -> 31.34 (the next pause is 0.73 s away),
    // 42.09 -> 41.22 is 0.87 s away, outside the 0.8 s snap window, so it stays 42.092.
    assertThat(cut1).isEqualByComparingTo("12.16");
    assertThat(cut2).isEqualByComparingTo("23.50");
    assertThat(cut3).isEqualByComparingTo("31.34");
    assertThat(cut4).isEqualByComparingTo("42.092");
    assertThat(aligned.get(4)).isEqualByComparingTo("8.018");
  }

  @Test
  void spreadsExtraTimeProportionallyInsteadOfPilingItOnTheLastScene() {
    List<BigDecimal> planned = List.of(seconds("10"), seconds("10"), seconds("10"), seconds("10"));

    List<BigDecimal> aligned = NarrationTimeline.align(planned, CUTS, seconds("48.0"), List.of());

    assertThat(NarrationTimeline.totalDuration(aligned, CUTS)).isEqualByComparingTo("48.0");
    assertThat(aligned).allSatisfy(duration -> assertThat(duration).isEqualByComparingTo("12.0"));
  }

  @Test
  void scalesDownWhenTheVoiceIsShorterThanPlanned() {
    List<BigDecimal> planned = List.of(seconds("10"), seconds("10"), seconds("10"), seconds("10"));

    List<BigDecimal> aligned = NarrationTimeline.align(planned, CUTS, seconds("32.0"), List.of());

    assertThat(NarrationTimeline.totalDuration(aligned, CUTS)).isEqualByComparingTo("32.0");
    assertThat(aligned).allSatisfy(duration -> assertThat(duration).isEqualByComparingTo("8.0"));
  }

  @Test
  void usesMeasuredCutPointsWhenWordTimingsAreKnown() {
    List<BigDecimal> planned = List.of(seconds("10"), seconds("10"), seconds("10"), seconds("10"));

    List<BigDecimal> aligned =
        NarrationTimeline.align(
            planned,
            CUTS,
            seconds("40.0"),
            List.of(),
            List.of(seconds("6.5"), seconds("18.25"), seconds("27.0")));

    assertThat(aligned.get(0)).isEqualByComparingTo("6.500");
    assertThat(aligned.get(1)).isEqualByComparingTo("11.750");
    assertThat(aligned.get(2)).isEqualByComparingTo("8.750");
    assertThat(aligned.get(3)).isEqualByComparingTo("13.000");
  }

  @Test
  void compensatesCrossFadeOverlapSoTheTimelineStillMatchesTheNarration() {
    List<BigDecimal> planned =
        List.of(seconds("12"), seconds("11"), seconds("9"), seconds("10"), seconds("8"));

    List<BigDecimal> aligned =
        NarrationTimeline.align(planned, CUTS, seconds("50.11"), narrationPauses());
    List<BigDecimal> faded =
        NarrationTimeline.align(planned, FADES, seconds("50.11"), narrationPauses());

    assertThat(NarrationTimeline.totalDuration(faded, FADES)).isEqualByComparingTo("50.11");
    // Cross-fade overlap shortens the timeline, so the scenes differ from the hard-cut ones.
    assertThat(faded).isNotEqualTo(aligned);
    assertThat(faded).allSatisfy(duration -> assertThat(duration).isPositive());
  }

  @Test
  void keepsAuthoredTimingWhenThereIsNoVoice() {
    List<BigDecimal> planned = List.of(seconds("2"), seconds("2"));

    List<BigDecimal> aligned =
        NarrationTimeline.align(
            planned, List.of(TransitionKind.CUT, TransitionKind.CUT), null, List.of());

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

  /**
   * The caption clock has to match the FFmpeg xfade arithmetic: a 0.5 s cross-fade makes the next
   * scene visible 0.5 s before the previous clip ends, so scene two becomes visible at 4.0 - 0.5 =
   * 3.5 s, not at 4.0 s (REQ-VQ-06).
   */
  @Test
  void sceneStartsFollowTheSameCrossFadeArithmeticAsTheFfmpegXfadeOffsets() {
    List<BigDecimal> durations = List.of(seconds("4"), seconds("4"), seconds("4"));

    List<BigDecimal> faded =
        NarrationTimeline.sceneStarts(durations, List.of(TransitionKind.FADE, TransitionKind.FADE));
    assertThat(faded).containsExactly(seconds("0.000"), seconds("3.500"), seconds("7.000"));
    // The last scene is fully visible at 7.0 s and the whole timeline is 11 s: 4 + 4 + 4 - 2 * 0.5.
    assertThat(
            NarrationTimeline.totalDuration(
                durations, List.of(TransitionKind.FADE, TransitionKind.FADE)))
        .isEqualByComparingTo("11");

    List<BigDecimal> cut =
        NarrationTimeline.sceneStarts(durations, List.of(TransitionKind.CUT, TransitionKind.CUT));
    assertThat(cut).containsExactly(seconds("0.000"), seconds("4.000"), seconds("8.000"));
    assertThat(NarrationTimeline.sceneStarts(List.of(seconds("5")), List.of(TransitionKind.CUT)))
        .containsExactly(seconds("0.000"));
    assertThat(NarrationTimeline.sceneStarts(List.of(), List.of())).isEmpty();
  }
}
