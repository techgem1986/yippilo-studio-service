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

  @Test
  void recordsTheCheckVersionAndEveryEvaluatedCheckOnTheStoredReport() {
    RenderQualityCheck.Report report =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
            true,
            false);

    assertThat(report.checkVersion()).isEqualTo(RenderQualityCheck.CHECK_VERSION);
    assertThat(report.status()).isEqualTo(RenderQualityCheck.CheckStatus.PASS);
    assertThat(report.checks())
        .contains(
            RenderQualityCheck.CHECK_TIMELINE,
            RenderQualityCheck.CHECK_CAPTION_TEXT,
            RenderQualityCheck.CHECK_CAPTION_TIMING,
            RenderQualityCheck.CHECK_VISUAL_PACING,
            RenderQualityCheck.CHECK_IMAGE_ORIENTATION,
            RenderQualityCheck.CHECK_AUDIO_NARRATION);
    // The stored map says which checks ran, so a later version can tell a pass from "not checked".
    assertThat(report.toMap())
        .containsEntry("checkVersion", RenderQualityCheck.CHECK_VERSION)
        .containsEntry("status", "PASS")
        .containsKey("checks");
  }

  @Test
  void blocksTwoCaptionCuesThatShareTheScreen() {
    List<RenderQualityCheck.CueWindow> windows =
        List.of(
            new RenderQualityCheck.CueWindow(
                new BigDecimal("0.00"), new BigDecimal("1.50"), "The dragon tried"),
            new RenderQualityCheck.CueWindow(
                new BigDecimal("1.20"), new BigDecimal("2.40"), "to breathe fire"));

    RenderQualityCheck.Report report =
        RenderQualityCheck.withCaptionWindows(
            RenderQualityCheck.evaluate(
                AspectRatio.PORTRAIT,
                List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
                true,
                false),
            windows);

    assertThat(report.publishable()).isFalse();
    assertThat(report.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("CAPTION_OVERLAP");
    assertThat(report.checks()).contains(RenderQualityCheck.CHECK_CAPTION_WINDOWS);
  }

  @Test
  void passesExclusiveCaptionWindowsAndBlocksBackwardsOrEmptyOnes() {
    RenderQualityCheck.Report base =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
            true,
            false);

    RenderQualityCheck.Report exclusive =
        RenderQualityCheck.withCaptionWindows(
            base,
            List.of(
                new RenderQualityCheck.CueWindow(
                    new BigDecimal("0.00"), new BigDecimal("1.20"), "one"),
                new RenderQualityCheck.CueWindow(
                    new BigDecimal("1.20"), new BigDecimal("2.40"), "two")));
    assertThat(exclusive.publishable()).isTrue();

    RenderQualityCheck.Report disordered =
        RenderQualityCheck.withCaptionWindows(
            base,
            List.of(
                new RenderQualityCheck.CueWindow(
                    new BigDecimal("2.00"), new BigDecimal("2.00"), "empty"),
                new RenderQualityCheck.CueWindow(
                    new BigDecimal("1.00"), new BigDecimal("1.50"), "earlier")));
    assertThat(disordered.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("CAPTION_NONMONOTONIC", "CAPTION_EMPTY");
  }

  @Test
  void bindsTheReportToTheRenderedFileAndBlocksAVideoOfTheWrongLength() {
    RenderQualityCheck.Report base =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
            true,
            false);

    RenderQualityCheck.Report bound =
        RenderQualityCheck.withRenderOutput(
            base,
            "render-1",
            "users/u/videos/p/renders/render-1/output.mp4",
            new BigDecimal("12.4"),
            new BigDecimal("12.0"));
    assertThat(bound.publishable()).isTrue();
    assertThat(bound.bindings())
        .containsEntry("renderId", "render-1")
        .containsEntry("outputObjectKey", "users/u/videos/p/renders/render-1/output.mp4");
    assertThat(bound.checks()).contains(RenderQualityCheck.CHECK_RENDER_OUTPUT);
    assertThat(bound.toMap()).containsEntry("renderId", "render-1");

    RenderQualityCheck.Report truncated =
        RenderQualityCheck.withRenderOutput(
            base,
            "render-1",
            "users/u/videos/p/renders/render-1/output.mp4",
            new BigDecimal("6.2"),
            new BigDecimal("12.0"));
    assertThat(truncated.publishable()).isFalse();
    assertThat(truncated.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("RENDER_DURATION_MISMATCH");
  }

  @Test
  void flagsACaptionThatKeepsTheWordCountButNotTheWords() {
    RenderQualityCheck.Report report =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(
                scene(
                    1,
                    "4.0",
                    "the dragon tried to breathe fire",
                    "the dragon tried to sneeze fire",
                    768,
                    1344,
                    90.0)),
            true,
            false);

    // The subtitle field is editable, so a reworded caption is a review question, not a blocker.
    assertThat(report.publishable()).isTrue();
    assertThat(report.warnings())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("CAPTION_TEXT_MISMATCH");
    assertThat(report.warnings().get(0).detail())
        .contains("word 5")
        .contains("sneeze")
        .contains("breathe");
  }

  @Test
  void judgesPacingOnTheDurationThePictureReallyHasOnScreen() {
    // Authored 4 s, but the narration-aligned render holds it for 7.4 s.
    RenderQualityCheck.Scene stretched =
        new RenderQualityCheck.Scene(
            1,
            new BigDecimal("4.0"),
            "line",
            "line",
            768,
            1344,
            90.0,
            new BigDecimal("7.400"),
            "asset-1");

    RenderQualityCheck.Report report =
        RenderQualityCheck.evaluate(AspectRatio.PORTRAIT, List.of(stretched), true, false);

    assertThat(report.publishable()).isFalse();
    assertThat(report.blocking())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("VISUAL_PACING");
    assertThat(report.blocking().get(0).detail()).contains("7.4s").contains("authored 4s");
  }

  @Test
  void warnsWhenTwoNeighbouringScenesShowTheSamePicture() {
    RenderQualityCheck.Scene first =
        new RenderQualityCheck.Scene(
            1, new BigDecimal("4.0"), "line one", "line one", 768, 1344, 90.0, null, "asset-1");
    RenderQualityCheck.Scene second =
        new RenderQualityCheck.Scene(
            2, new BigDecimal("4.0"), "line two", "line two", 768, 1344, 90.0, null, "asset-1");
    RenderQualityCheck.Scene third =
        new RenderQualityCheck.Scene(
            3, new BigDecimal("4.0"), "line three", "line three", 768, 1344, 90.0, null, "asset-2");

    RenderQualityCheck.Report report =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT, List.of(first, second, third), true, false);

    assertThat(report.publishable()).isTrue();
    assertThat(report.warnings())
        .extracting(RenderQualityCheck.Finding::code)
        .containsExactly("VISUAL_REPEATED");
    assertThat(report.warnings().get(0).detail())
        .contains("scene 2")
        .contains("scene 1")
        .contains("asset-1");
    assertThat(report.checks()).contains(RenderQualityCheck.CHECK_VISUAL_VARIETY);
  }

  @Test
  void recordsTheLetteringCheckOutcomeWithoutEverPassingAnUnavailableCheck() {
    RenderQualityCheck.Report base =
        RenderQualityCheck.evaluate(
            AspectRatio.PORTRAIT,
            List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
            true,
            false);

    RenderQualityCheck.Report lettering =
        RenderQualityCheck.withImageTextFindings(
            base,
            List.of(RenderQualityCheck.ImageText.lettering(1, "asset-1", "FOLLOW FOR MORE", 0.93)));
    assertThat(lettering.publishable()).as("OCR is a review finding, not a blocker").isTrue();
    assertThat(lettering.warnings())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("IMAGE_TEXT_DETECTED");
    assertThat(lettering.warnings().get(0).detail())
        .contains("FOLLOW FOR MORE")
        .contains("confidence 93%");
    assertThat(lettering.checks()).contains(RenderQualityCheck.CHECK_IMAGE_TEXT);

    RenderQualityCheck.Report clean =
        RenderQualityCheck.withImageTextFindings(
            base, List.of(RenderQualityCheck.ImageText.clean(1, "asset-1")));
    assertThat(clean.findings()).isEmpty();
    assertThat(clean.status()).isEqualTo(RenderQualityCheck.CheckStatus.PASS);

    RenderQualityCheck.Report unavailable =
        RenderQualityCheck.withImageTextFindings(
            base,
            List.of(RenderQualityCheck.ImageText.unavailable(1, "asset-1", "TASK_NOT_ROUTED")));
    assertThat(unavailable.status())
        .as("an unavailable detector is an unknown outcome, never a pass")
        .isEqualTo(RenderQualityCheck.CheckStatus.UNKNOWN);
    assertThat(unavailable.warnings())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("IMAGE_TEXT_CHECK_UNAVAILABLE");
    assertThat(unavailable.publishable())
        .as("an operator who did not enable the check is not blocked by it")
        .isTrue();
  }

  @Test
  void reportsATechnicallyPassingRenderThatNeededCaptionRepairsAsAReviewFinding() {
    RenderQualityCheck.Report report =
        RenderQualityCheck.withCaptionRepairs(
            RenderQualityCheck.evaluate(
                AspectRatio.PORTRAIT,
                List.of(scene(1, "4.0", "line", "line", 768, 1344, 90.0)),
                true,
                false),
            List.of("CAPTION_OVERLAP"));

    assertThat(report.publishable()).isTrue();
    assertThat(report.warnings())
        .extracting(RenderQualityCheck.Finding::code)
        .contains("CAPTION_TIMING_REPAIRED");
    assertThat(report.toMap()).containsEntry("publishable", true);
  }
}
