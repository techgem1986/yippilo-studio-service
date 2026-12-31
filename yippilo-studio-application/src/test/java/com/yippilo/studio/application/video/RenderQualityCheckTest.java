package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.domain.content.AspectRatio;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class RenderQualityCheckTest {

  private static RenderQualityCheck.Scene scene(
      int number,
      String duration,
      String narration,
      String subtitle,
      Integer width,
      Integer height,
      Double luma) {
    return new RenderQualityCheck.Scene(
        number, new BigDecimal(duration), narration, subtitle, width, height, luma);
  }

  @Test
  void passesAGoodManifest() {
    RenderQualityCheck.Report report =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(
                scene(
                    1,
                    "4.0",
                    "The station sign flickers twice.",
                    "The station sign flickers twice.",
                    768,
                    1344,
                    110.0)),
            true,
            false);

    assertThat(report.publishable()).isTrue();
    assertThat(report.summary()).isEqualTo("Quality gate passed.");
  }

  @Test
  void blocksAPictureHeldLongerThanSixSeconds() {
    RenderQualityCheck.Report report =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "20.0", "line", "line", 768, 1344, 90.0)),
            true,
            false);

    assertThat(report.publishable()).isFalse();
    assertThat(report.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("VISUAL_PACING");
  }

  @Test
  void quotesTheRecordedReasonWhenCaptionTimingIsOnlyEstimated() {
    RenderQualityCheck.Report report =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "the words", "the words", 768, 1344, 90.0)),
            true,
            true,
            null,
            "transcription model @cf/deepgram/flux returned no word timestamps");

    assertThat(report.publishable()).isFalse();
    assertThat(report.summary())
        .contains("CAPTION_TIMING_ESTIMATED")
        .contains("transcription model @cf/deepgram/flux returned no word timestamps");
  }

  @Test
  void blocksWhenTimingIsOnlyEstimatedOrWordsAreMissingOrEllipsized() {
    RenderQualityCheck.Report estimated =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "the words", "the words", 768, 1344, 90.0)),
            true,
            true);
    assertThat(estimated.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("CAPTION_TIMING_ESTIMATED");

    RenderQualityCheck.Report truncated =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(
                scene(
                    1,
                    "4.0",
                    "revealing smooth flowing curtains",
                    "revealing smooth …",
                    768,
                    1344,
                    90.0)),
            true,
            false);
    assertThat(truncated.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("CAPTION_ELLIPSIZED", "CAPTION_WORDS_MISSING");
  }

  @Test
  void blocksALandscapeImageOnAPortraitVideoAndWarnsAboutDarkStills() {
    RenderQualityCheck.Report report =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "line", "line", 1344, 768, 44.0)),
            true,
            false);

    assertThat(report.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("IMAGE_ORIENTATION");
    assertThat(report.warnings())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("IMAGE_DARK");
    assertThat(report.toMap()).containsEntry("publishable", false);
  }

  @Test
  void blocksWhenTheNarrationTrackIsMissing() {
    RenderQualityCheck.Report report =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
            false,
            true);

    assertThat(report.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("AUDIO_NARRATION_MISSING");
  }

  @Test
  void blocksWhenTheDeliveredLoudnessIsOutsideTheMinus14PlusMinus1Target() {
    RenderQualityCheck.Report quiet =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
            true,
            false,
            new java.math.BigDecimal("-18.4"));

    assertThat(quiet.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("AUDIO_LOUDNESS");

    // -14.6 LUFS is inside the ±1 tolerance.
    RenderQualityCheck.Report inRange =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
            true,
            false,
            new java.math.BigDecimal("-14.6"));

    assertThat(inRange.publishable()).isTrue();
  }

  @Test
  void addsTheMeasuredLoudnessCheckToAnAlreadyEvaluatedReport() {
    RenderQualityCheck.Report base =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
            true,
            false);

    RenderQualityCheck.Report checked =
        RenderQualityCheck.withMeasuredLoudness(base, new java.math.BigDecimal("-11.0"));

    assertThat(checked.publishable()).isFalse();
    assertThat(checked.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("AUDIO_LOUDNESS");
    // An unmeasured render passes the loudness check through untouched.
    assertThat(RenderQualityCheck.withMeasuredLoudness(base, null)).isSameAs(base);
  }
}
