package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.WordTiming;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The renderer only trusts stored narration word timings when they belong to the narrated text
 * (REQ-VQ-05). A single-scene video is aligned like any other; a mismatched, unordered or missing
 * timing list is reported as an estimate with a reason instead of being called verified timing.
 */
class NarrationTimingTest {

  private static WordTiming word(String text, int startMs, int endMs) {
    return new WordTiming(text, startMs, endMs);
  }

  @Test
  void alignsASingleSceneWithoutAnyCutPoints() {
    VideoRenderExecutor.NarrationTiming timing =
        VideoRenderExecutor.NarrationTiming.plan(
            List.of("The dragon could not breathe fire."),
            List.of(
                word("The", 0, 200),
                word("dragon", 200, 600),
                word("could", 600, 900),
                word("not", 900, 1100),
                word("breathe", 1100, 1500),
                word("fire", 1500, 1900)));

    assertThat(timing.aligned()).isTrue();
    assertThat(timing.issue()).isNull();
    assertThat(timing.cutSeconds()).isEmpty();
    assertThat(timing.sceneWordStartSeconds(0, BigDecimal.ZERO))
        .containsExactly(
            new BigDecimal("0.000"),
            new BigDecimal("0.200"),
            new BigDecimal("0.600"),
            new BigDecimal("0.900"),
            new BigDecimal("1.100"),
            new BigDecimal("1.500"));
  }

  @Test
  void reportsAWordCountMismatchInsteadOfClaimingVerifiedTiming() {
    VideoRenderExecutor.NarrationTiming timing =
        VideoRenderExecutor.NarrationTiming.plan(
            List.of("The dragon could not breathe fire."),
            List.of(word("The", 0, 200), word("dragon", 200, 600)));

    assertThat(timing.aligned()).isFalse();
    assertThat(timing.issue()).contains("6 word(s)").contains("2");
    assertThat(timing.sceneWordStartSeconds(0, BigDecimal.ZERO)).isNull();
  }

  @Test
  void reportsTimingsThatBelongToADifferentText() {
    VideoRenderExecutor.NarrationTiming timing =
        VideoRenderExecutor.NarrationTiming.plan(
            List.of("The dragon could not breathe fire."),
            List.of(
                word("A", 0, 200),
                word("train", 200, 600),
                word("left", 600, 900),
                word("the", 900, 1100),
                word("station", 1100, 1500),
                word("early", 1500, 1900)));

    assertThat(timing.aligned()).isFalse();
    assertThat(timing.issue()).contains("do not match the narration text");
  }

  @Test
  void reportsWordTimingsThatRunBackwards() {
    VideoRenderExecutor.NarrationTiming timing =
        VideoRenderExecutor.NarrationTiming.plan(
            List.of("Two words."), List.of(word("Two", 900, 1200), word("words.", 300, 800)));

    assertThat(timing.aligned()).isFalse();
    assertThat(timing.issue()).contains("not in narration order");
  }

  @Test
  void reportsTheMissingTimingsWhenNoNarrationWasTranscribed() {
    VideoRenderExecutor.NarrationTiming timing =
        VideoRenderExecutor.NarrationTiming.plan(List.of("Two words."), List.of());

    assertThat(timing.aligned()).isFalse();
    assertThat(timing.issue()).contains("no narration word timings");
  }

  @Test
  void placesEverySceneOnItsFirstSpokenWordAcrossSeveralScenes() {
    VideoRenderExecutor.NarrationTiming timing =
        VideoRenderExecutor.NarrationTiming.plan(
            List.of("First line here.", "Second line here."),
            List.of(
                word("First", 100, 400),
                word("line", 400, 700),
                word("here.", 700, 900),
                word("Second", 2500, 2800),
                word("line", 2800, 3100),
                word("here.", 3100, 3300)));

    assertThat(timing.aligned()).isTrue();
    assertThat(timing.cutSeconds()).containsExactly(new BigDecimal("2.500"));
    assertThat(timing.sceneWordStartSeconds(1, new BigDecimal("2.500")))
        .containsExactly(new BigDecimal("0.000"), new BigDecimal("0.300"), new BigDecimal("0.600"));
  }
}
