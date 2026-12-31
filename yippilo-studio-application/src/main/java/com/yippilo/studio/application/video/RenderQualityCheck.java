package com.yippilo.studio.application.video;

import com.yippilo.studio.application.media.ForcedAligner;
import com.yippilo.studio.application.media.NarrationTimings;
import com.yippilo.studio.domain.content.AspectRatio;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Publish quality gate (FR-VID-015): evaluates a video project's manifest, visuals and audio
 * against the checks a short-form video has to pass before it may be published.
 *
 * <p>Each finding carries a {@code code}, a {@code blocking} flag and a human readable detail. A
 * blocking finding keeps the video from being published automatically; warnings are informational
 * only. The report is stored on the render record and can be re-evaluated from the manifest before
 * a render is requested, so the automation stops at {@code VIDEO_APPROVAL} instead of rendering and
 * publishing a video that cannot pass.
 */
public final class RenderQualityCheck {

  /** A maximum picture duration: anything longer reads as a frozen video on a phone. */
  public static final BigDecimal MAX_PICTURE_SECONDS = new BigDecimal("6");

  /** Mean luma below which a still is a warning (too dark to read on a phone screen). */
  public static final double DARK_IMAGE_LUMA = 60.0;

  /** Target integrated loudness of the delivered mix (LUFS) and the accepted tolerance. */
  public static final java.math.BigDecimal TARGET_LOUDNESS = new java.math.BigDecimal("-14");

  public static final java.math.BigDecimal LOUDNESS_TOLERANCE = new java.math.BigDecimal("1");

  /** One evaluated check. */
  public record Finding(String code, boolean blocking, String detail) {}

  /** The gate result: findings plus whether the video may be published. */
  public record Report(List<Finding> findings) {

    public Report {
      findings = findings == null ? List.of() : List.copyOf(findings);
    }

    public boolean publishable() {
      return findings.stream().noneMatch(Finding::blocking);
    }

    public List<Finding> blocking() {
      return findings.stream().filter(Finding::blocking).toList();
    }

    public List<Finding> warnings() {
      return findings.stream().filter(finding -> !finding.blocking()).toList();
    }

    /** JSON-friendly form stored on the render record. */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<>();
      map.put("publishable", publishable());
      List<Map<String, Object>> items = new ArrayList<>(findings.size());
      for (Finding finding : findings) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("code", finding.code());
        item.put("blocking", finding.blocking());
        item.put("detail", finding.detail());
        items.add(item);
      }
      map.put("findings", items);
      return map;
    }

    /** A short human-readable summary for run notes and notifications. */
    public String summary() {
      List<Finding> blocking = blocking();
      if (blocking.isEmpty()) {
        return "Quality gate passed.";
      }
      List<String> parts = new ArrayList<>(blocking.size());
      for (Finding finding : blocking) {
        parts.add(finding.code() + " (" + finding.detail() + ")");
      }
      return "Quality gate blocked: " + String.join("; ", parts);
    }
  }

  /** One scene as the gate sees it (manifest values, not the rendered frames). */
  public record Scene(
      int sceneNumber,
      BigDecimal durationSeconds,
      String narration,
      String subtitle,
      Integer imageWidth,
      Integer imageHeight,
      Double meanLuma) {}

  private RenderQualityCheck() {}

  /**
   * Evaluates the manifest-level checks that do not need the rendered file: caption sync, caption
   * text, visual pacing, image orientation, audio presence and image brightness.
   */
  public static Report evaluate(
      AspectRatio aspectRatio,
      List<Scene> scenes,
      boolean narrationPresent,
      boolean timingEstimated) {
    return evaluate(aspectRatio, scenes, narrationPresent, timingEstimated, null, null);
  }

  /**
   * Evaluates the manifest checks plus the measured integrated loudness of the delivered mix when
   * the renderer reported one (the target is -14 LUFS ±1).
   */
  public static Report evaluate(
      AspectRatio aspectRatio,
      List<Scene> scenes,
      boolean narrationPresent,
      boolean timingEstimated,
      BigDecimal integratedLoudness) {
    return evaluate(
        aspectRatio, scenes, narrationPresent, timingEstimated, integratedLoudness, null);
  }

  /**
   * Same as {@link #evaluate(AspectRatio, List, boolean, boolean, BigDecimal)} and quotes the
   * recorded reason when the narration carries no word timings, so the operator can fix the
   * transcription route instead of guessing.
   */
  public static Report evaluate(
      AspectRatio aspectRatio,
      List<Scene> scenes,
      boolean narrationPresent,
      boolean timingEstimated,
      BigDecimal integratedLoudness,
      String timingIssue) {
    List<Finding> findings = new ArrayList<>();
    if (scenes == null || scenes.isEmpty()) {
      findings.add(new Finding("TIMELINE_EMPTY", true, "the timeline has no scenes"));
      return new Report(findings);
    }
    if (timingEstimated) {
      findings.add(
          new Finding(
              "CAPTION_TIMING_ESTIMATED",
              true,
              "captions are timed from an estimate because narration word timings are missing"
                  + (timingIssue == null || timingIssue.isBlank()
                      ? ""
                      : " (" + timingIssue.strip() + ")")));
    }
    checkCaptions(scenes, findings);
    checkPacing(scenes, findings);
    checkImageOrientation(aspectRatio, scenes, findings);
    checkBrightness(scenes, findings);
    if (!narrationPresent) {
      findings.add(new Finding("AUDIO_NARRATION_MISSING", true, "the narration track is missing"));
    }
    if (integratedLoudness != null && narrationPresent) {
      BigDecimal delta = integratedLoudness.subtract(TARGET_LOUDNESS).abs();
      if (delta.compareTo(LOUDNESS_TOLERANCE) > 0) {
        findings.add(
            new Finding(
                "AUDIO_LOUDNESS",
                true,
                "rendered mix is "
                    + integratedLoudness.setScale(1, java.math.RoundingMode.HALF_UP).toPlainString()
                    + " LUFS, outside the "
                    + TARGET_LOUDNESS.toPlainString()
                    + " ±"
                    + LOUDNESS_TOLERANCE.toPlainString()
                    + " target"));
      }
    }
    return new Report(findings);
  }

  /**
   * Adds the delivered-mix loudness check to an already-evaluated report (the renderer only knows
   * the loudness after the MP4 exists).
   */
  public static Report withMeasuredLoudness(Report report, BigDecimal integratedLoudness) {
    if (report == null || integratedLoudness == null) {
      return report;
    }
    List<Finding> findings = new ArrayList<>(report.findings());
    BigDecimal delta = integratedLoudness.subtract(TARGET_LOUDNESS).abs();
    if (delta.compareTo(LOUDNESS_TOLERANCE) > 0) {
      findings.add(
          new Finding(
              "AUDIO_LOUDNESS",
              true,
              "rendered mix is "
                  + integratedLoudness.setScale(1, java.math.RoundingMode.HALF_UP).toPlainString()
                  + " LUFS, outside the "
                  + TARGET_LOUDNESS.toPlainString()
                  + " ±"
                  + LOUDNESS_TOLERANCE.toPlainString()
                  + " target"));
    }
    return new Report(findings);
  }

  /** Caption text: every narration word must appear in the captions and no cue is ellipsized. */
  private static void checkCaptions(List<Scene> scenes, List<Finding> findings) {
    for (Scene scene : scenes) {
      String narration = scene.narration() == null ? "" : scene.narration();
      String subtitle = scene.subtitle() == null ? "" : scene.subtitle();
      if (subtitle.contains("…") && !narration.contains("…")) {
        findings.add(
            new Finding(
                "CAPTION_ELLIPSIZED",
                true,
                "scene " + scene.sceneNumber() + " caption was truncated with an ellipsis"));
      }
      List<String> expected = ForcedAligner.words(narration);
      List<String> shown = ForcedAligner.words(subtitle);
      if (!expected.isEmpty() && shown.size() < expected.size()) {
        findings.add(
            new Finding(
                "CAPTION_WORDS_MISSING",
                true,
                "scene "
                    + scene.sceneNumber()
                    + " caption is missing "
                    + (expected.size() - shown.size())
                    + " word(s)"));
      }
    }
  }

  /** Visual pacing: no picture may be held longer than {@link #MAX_PICTURE_SECONDS}. */
  private static void checkPacing(List<Scene> scenes, List<Finding> findings) {
    for (Scene scene : scenes) {
      if (scene.durationSeconds() != null
          && scene.durationSeconds().compareTo(MAX_PICTURE_SECONDS) > 0) {
        findings.add(
            new Finding(
                "VISUAL_PACING",
                true,
                "scene "
                    + scene.sceneNumber()
                    + " holds one picture for "
                    + scene.durationSeconds().stripTrailingZeros().toPlainString()
                    + "s"));
      }
    }
  }

  /** Image size: a portrait video needs a portrait (or square) image, not a wide landscape one. */
  private static void checkImageOrientation(
      AspectRatio aspectRatio, List<Scene> scenes, List<Finding> findings) {
    if (aspectRatio == null) {
      return;
    }
    for (Scene scene : scenes) {
      Integer width = scene.imageWidth();
      Integer height = scene.imageHeight();
      if (width == null || height == null || width <= 0 || height <= 0) {
        continue;
      }
      boolean portraitImage = height > width;
      boolean portraitFrame = aspectRatio == AspectRatio.PORTRAIT;
      boolean landscapeImage = width > height;
      boolean landscapeFrame = aspectRatio == AspectRatio.LANDSCAPE;
      if ((portraitFrame && landscapeImage) || (landscapeFrame && portraitImage)) {
        findings.add(
            new Finding(
                "IMAGE_ORIENTATION",
                true,
                "scene "
                    + scene.sceneNumber()
                    + " image is "
                    + width
                    + "x"
                    + height
                    + " for a "
                    + aspectRatio.value()
                    + " frame"));
      }
    }
  }

  /** Brightness: a dark still is a warning (it is readable but hard to see on a phone). */
  private static void checkBrightness(List<Scene> scenes, List<Finding> findings) {
    for (Scene scene : scenes) {
      Double luma = scene.meanLuma();
      if (luma != null && !luma.isNaN() && luma < DARK_IMAGE_LUMA) {
        findings.add(
            new Finding(
                "IMAGE_DARK",
                false,
                "scene "
                    + scene.sceneNumber()
                    + " image mean luma "
                    + Math.round(luma)
                    + " is below "
                    + Math.round(DARK_IMAGE_LUMA)));
      }
    }
  }

  /** Word timings present in narration metadata? Used for the caption-sync check. */
  public static boolean hasWordTimings(Map<String, Object> narrationMetadata) {
    return !NarrationTimings.read(narrationMetadata).isEmpty();
  }
}
