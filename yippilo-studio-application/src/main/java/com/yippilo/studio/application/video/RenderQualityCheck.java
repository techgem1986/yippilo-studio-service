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

  /**
   * Version of the checks this class evaluates. A report stored by an older version cannot be used
   * to authorize a publish: a check that did not exist when the report was written must not be read
   * as a pass (REQ-VQ-09).
   */
  public static final String CHECK_VERSION = "3";

  /** Evaluated check codes. A report lists every check that ran, pass or fail. */
  public static final String CHECK_TIMELINE = "TIMELINE";

  public static final String CHECK_CAPTION_TIMING = "CAPTION_TIMING";
  public static final String CHECK_CAPTION_TEXT = "CAPTION_TEXT";
  public static final String CHECK_CAPTION_WINDOWS = "CAPTION_WINDOWS";
  public static final String CHECK_VISUAL_PACING = "VISUAL_PACING";
  public static final String CHECK_VISUAL_VARIETY = "VISUAL_VARIETY";
  public static final String CHECK_IMAGE_ORIENTATION = "IMAGE_ORIENTATION";
  public static final String CHECK_IMAGE_BRIGHTNESS = "IMAGE_BRIGHTNESS";
  public static final String CHECK_IMAGE_TEXT = "IMAGE_TEXT";
  public static final String CHECK_AUDIO_NARRATION = "AUDIO_NARRATION";
  public static final String CHECK_AUDIO_LOUDNESS = "AUDIO_LOUDNESS";
  public static final String CHECK_RENDER_OUTPUT = "RENDER_OUTPUT";

  /** A maximum picture duration: anything longer reads as a frozen video on a phone. */
  public static final BigDecimal MAX_PICTURE_SECONDS = new BigDecimal("6");

  /** Mean luma below which a still is a warning (too dark to read on a phone screen). */
  public static final double DARK_IMAGE_LUMA = 60.0;

  /** Target integrated loudness of the delivered mix (LUFS) and the accepted tolerance. */
  public static final java.math.BigDecimal TARGET_LOUDNESS = new java.math.BigDecimal("-14");

  public static final java.math.BigDecimal LOUDNESS_TOLERANCE = new java.math.BigDecimal("1");

  /**
   * How far the delivered MP4 may differ from the planned timeline (cross-fades, frame rounding).
   */
  public static final BigDecimal RENDER_DURATION_TOLERANCE = new BigDecimal("0.75");

  /** One evaluated check. */
  public record Finding(String code, CheckStatus status, Severity severity, String detail) {

    /**
     * A blocking finding is a deterministic failure; a warning is informational or a review flag.
     */
    public Finding(String code, boolean blocking, String detail) {
      this(code, CheckStatus.FAIL, blocking ? Severity.BLOCKER : Severity.REVIEW, detail);
    }

    public boolean blocking() {
      return severity == Severity.BLOCKER && status != CheckStatus.PASS;
    }
  }

  /** Outcome of a single check: a check that could not run is UNKNOWN, never a pass. */
  public enum CheckStatus {
    PASS,
    FAIL,
    UNKNOWN
  }

  /**
   * How much a finding matters: blockers hold automatic publishing, review findings ask a human.
   */
  public enum Severity {
    BLOCKER,
    REVIEW,
    INFO
  }

  /** The gate result: findings, the checks that ran and what the report is bound to. */
  public record Report(
      String checkVersion,
      List<Finding> findings,
      List<String> checks,
      Map<String, Object> bindings) {

    public Report {
      checkVersion = checkVersion == null ? CHECK_VERSION : checkVersion;
      findings = findings == null ? List.of() : List.copyOf(findings);
      checks = checks == null ? List.of() : List.copyOf(checks);
      bindings =
          bindings == null
              ? Map.of()
              : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(bindings));
    }

    /** Report with the current check version and no recorded checks (legacy shape). */
    public Report(List<Finding> findings) {
      this(CHECK_VERSION, findings, List.of(), Map.of());
    }

    public boolean publishable() {
      return findings.stream().noneMatch(Finding::blocking);
    }

    public List<Finding> blocking() {
      return findings.stream().filter(Finding::blocking).toList();
    }

    public List<Finding> warnings() {
      return findings.stream()
          .filter(finding -> !finding.blocking() && finding.status() != CheckStatus.PASS)
          .toList();
    }

    /** The same report (version, checks, bindings) with a replaced finding list. */
    public Report withFindings(List<Finding> updated) {
      return new Report(checkVersion, updated, checks, bindings);
    }

    /** The same report with an extra evaluated check code. */
    public Report withCheck(String check) {
      if (checks.contains(check)) {
        return this;
      }
      List<String> updated = new ArrayList<>(checks);
      updated.add(check);
      return new Report(checkVersion, findings, updated, bindings);
    }

    /** Overall outcome: a blocker fails the report, an unknown check keeps it unresolved. */
    public CheckStatus status() {
      if (!publishable()) {
        return CheckStatus.FAIL;
      }
      return findings.stream().anyMatch(finding -> finding.status() == CheckStatus.UNKNOWN)
          ? CheckStatus.UNKNOWN
          : CheckStatus.PASS;
    }

    /** JSON-friendly form stored on the render record. */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<>(bindings);
      map.put("publishable", publishable());
      map.put("checkVersion", checkVersion);
      map.put("status", status().name());
      map.put("checks", List.copyOf(checks));
      List<Map<String, Object>> items = new ArrayList<>(findings.size());
      for (Finding finding : findings) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("code", finding.code());
        item.put("status", finding.status().name());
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
      Double meanLuma,
      BigDecimal renderedDurationSeconds,
      String visualKey) {

    public Scene {
      visualKey = visualKey == null || visualKey.isBlank() ? null : visualKey.trim();
    }

    /** Manifest-only scene: the authored duration is all that is known before a render. */
    public Scene(
        int sceneNumber,
        BigDecimal durationSeconds,
        String narration,
        String subtitle,
        Integer imageWidth,
        Integer imageHeight,
        Double meanLuma) {
      this(
          sceneNumber,
          durationSeconds,
          narration,
          subtitle,
          imageWidth,
          imageHeight,
          meanLuma,
          null,
          null);
    }

    /**
     * The duration the picture is really on screen for: the narration-aligned duration the renderer
     * measured when it has one, the authored duration otherwise. Judging pacing on the authored
     * value let a scene whose narration was twice as long hold one still for twelve seconds and
     * still pass the six-second rule (REQ-VQ-08).
     */
    public BigDecimal effectiveDurationSeconds() {
      return renderedDurationSeconds != null ? renderedDurationSeconds : durationSeconds;
    }

    /** Identity of the picture: two neighbouring scenes with the same key show the same still. */
  }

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
      return new Report(CHECK_VERSION, findings, List.of(CHECK_TIMELINE), Map.of());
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
    checkVisualVariety(scenes, findings);
    checkImageOrientation(aspectRatio, scenes, findings);
    checkBrightness(scenes, findings);
    if (!narrationPresent) {
      findings.add(new Finding("AUDIO_NARRATION_MISSING", true, "the narration track is missing"));
    }
    List<String> checks = new ArrayList<>();
    checks.add(CHECK_TIMELINE);
    checks.add(CHECK_CAPTION_TIMING);
    checks.add(CHECK_CAPTION_TEXT);
    checks.add(CHECK_VISUAL_PACING);
    checks.add(CHECK_VISUAL_VARIETY);
    checks.add(CHECK_IMAGE_ORIENTATION);
    checks.add(CHECK_IMAGE_BRIGHTNESS);
    checks.add(CHECK_AUDIO_NARRATION);
    if (integratedLoudness != null && narrationPresent) {
      checks.add(CHECK_AUDIO_LOUDNESS);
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
    return new Report(CHECK_VERSION, findings, checks, Map.of());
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
    return report.withFindings(findings).withCheck(CHECK_AUDIO_LOUDNESS);
  }

  /** One caption window as the subtitle file carries it (already snapped to centiseconds). */
  public record CueWindow(BigDecimal startSeconds, BigDecimal endSeconds, String text) {}

  /**
   * What an OCR pass found in one generated picture (P2.3, REQ-VQ-03). {@code unavailable} means
   * the check could not run at all (no vision route, no credential, provider error) — it is
   * surfaced as an unresolved check and never counted as clean. {@code confidence} is the
   * provider's own, when it reports one.
   */
  public record ImageText(
      int sceneNumber,
      String assetId,
      String text,
      Double confidence,
      boolean unavailable,
      String detail) {

    public ImageText {
      text = text == null ? "" : text.strip();
      detail = detail == null ? "" : detail.strip();
    }

    /** A picture the check read and found no lettering in. */
    public static ImageText clean(int sceneNumber, String assetId) {
      return new ImageText(sceneNumber, assetId, "", null, false, "");
    }

    /** Lettering the image model painted into a picture that was asked for without text. */
    public static ImageText lettering(
        int sceneNumber, String assetId, String text, Double confidence) {
      return new ImageText(sceneNumber, assetId, text, confidence, false, "");
    }

    /** The check itself could not run. */
    public static ImageText unavailable(int sceneNumber, String assetId, String detail) {
      return new ImageText(sceneNumber, assetId, "", null, true, detail);
    }
  }

  /**
   * Records the OCR outcome for the generated pictures evaluated for this render. Unintended
   * lettering is a review finding (an image model can also legitimately be asked for a sign, and
   * OCR is a statistical read); an unavailable check is an <em>unknown</em> finding — surfaced,
   * never silently passed (REQ-VQ-03, REQ-VQ-09).
   */
  public static Report withImageTextFindings(Report report, List<ImageText> results) {
    if (report == null) {
      return null;
    }
    List<Finding> findings = new ArrayList<>(report.findings());
    for (ImageText result : results == null ? List.<ImageText>of() : results) {
      if (result.unavailable()) {
        findings.add(
            new Finding(
                "IMAGE_TEXT_CHECK_UNAVAILABLE",
                CheckStatus.UNKNOWN,
                Severity.REVIEW,
                "scene "
                    + result.sceneNumber()
                    + ": the lettering check could not run"
                    + (result.detail().isBlank() ? "" : " (" + result.detail() + ")")));
      } else if (!result.text().isBlank()) {
        findings.add(
            new Finding(
                "IMAGE_TEXT_DETECTED",
                CheckStatus.FAIL,
                Severity.REVIEW,
                "scene "
                    + result.sceneNumber()
                    + " picture carries lettering (\""
                    + excerpt(result.text())
                    + "\""
                    + (result.confidence() == null
                        ? ""
                        : ", confidence " + Math.round(result.confidence() * 100) + "%")
                    + ")"));
      }
    }
    return report.withFindings(findings).withCheck(CHECK_IMAGE_TEXT);
  }

  private static String excerpt(String text) {
    String flat = text.replaceAll("\\s+", " ").strip();
    return flat.length() <= 60 ? flat : flat.substring(0, 57) + "…";
  }

  /**
   * Checks the caption windows that were handed to the subtitle writer: no two cues may be on
   * screen at the same time, cues may not run backwards and no cue may have an empty window. This
   * is a deterministic blocker — a duplicated or overlapping caption is a defect, not a review
   * question (REQ-VQ-05).
   */
  public static Report withCaptionWindows(Report report, List<CueWindow> windows) {
    if (report == null) {
      return null;
    }
    List<Finding> findings = new ArrayList<>(report.findings());
    BigDecimal previousStart = null;
    BigDecimal previousEnd = null;
    int overlaps = 0;
    int disordered = 0;
    int empty = 0;
    for (CueWindow window : windows == null ? List.<CueWindow>of() : windows) {
      if (window == null || window.startSeconds() == null || window.endSeconds() == null) {
        continue;
      }
      if (window.endSeconds().compareTo(window.startSeconds()) <= 0) {
        empty++;
      }
      if (previousStart != null && window.startSeconds().compareTo(previousStart) < 0) {
        disordered++;
      }
      if (previousEnd != null && window.startSeconds().compareTo(previousEnd) < 0) {
        overlaps++;
      }
      previousStart = window.startSeconds();
      previousEnd = window.endSeconds();
    }
    if (overlaps > 0) {
      findings.add(
          new Finding(
              "CAPTION_OVERLAP",
              true,
              overlaps + " caption cue(s) start while the previous cue is still on screen"));
    }
    if (disordered > 0) {
      findings.add(
          new Finding(
              "CAPTION_NONMONOTONIC",
              true,
              disordered + " caption cue(s) start before the cue that precedes them"));
    }
    if (empty > 0) {
      findings.add(
          new Finding("CAPTION_EMPTY", true, empty + " caption cue(s) have no time on screen"));
    }
    return report.withFindings(findings).withCheck(CHECK_CAPTION_WINDOWS);
  }

  /**
   * Records timing defects the subtitle writer had to repair before emitting the ASS document. They
   * are review findings rather than blockers — the delivered file is exclusive — but they say the
   * timing upstream is wrong (REQ-VQ-11).
   */
  public static Report withCaptionRepairs(Report report, List<String> codes) {
    if (report == null || codes == null || codes.isEmpty()) {
      return report;
    }
    List<Finding> findings = new ArrayList<>(report.findings());
    findings.add(
        new Finding(
            "CAPTION_TIMING_REPAIRED",
            CheckStatus.FAIL,
            Severity.REVIEW,
            "caption timing was repaired before writing the subtitle file ("
                + String.join(", ", codes)
                + ")"));
    return report.withFindings(findings);
  }

  /**
   * Binds the report to the exact output it describes and checks that the delivered MP4 really has
   * the planned length: a report only authorizes the render it was computed for (REQ-VQ-09).
   */
  public static Report withRenderOutput(
      Report report,
      String renderId,
      String outputObjectKey,
      BigDecimal measuredDurationSeconds,
      BigDecimal expectedDurationSeconds) {
    if (report == null) {
      return null;
    }
    List<Finding> findings = new ArrayList<>(report.findings());
    if (measuredDurationSeconds != null && expectedDurationSeconds != null) {
      BigDecimal delta = measuredDurationSeconds.subtract(expectedDurationSeconds).abs();
      if (delta.compareTo(RENDER_DURATION_TOLERANCE) > 0) {
        findings.add(
            new Finding(
                "RENDER_DURATION_MISMATCH",
                true,
                "the rendered video is "
                    + measuredDurationSeconds
                        .setScale(2, java.math.RoundingMode.HALF_UP)
                        .toPlainString()
                    + "s but the timeline is "
                    + expectedDurationSeconds
                        .setScale(2, java.math.RoundingMode.HALF_UP)
                        .toPlainString()
                    + "s"));
      }
    }
    Map<String, Object> bindings = new LinkedHashMap<>(report.bindings());
    if (renderId != null && !renderId.isBlank()) {
      bindings.put("renderId", renderId);
    }
    if (outputObjectKey != null && !outputObjectKey.isBlank()) {
      bindings.put("outputObjectKey", outputObjectKey);
    }
    Report bound = new Report(report.checkVersion(), findings, report.checks(), bindings);
    return bound.withCheck(CHECK_RENDER_OUTPUT);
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
      } else if (expected.size() == shown.size() && !expected.isEmpty()) {
        // Same number of words is not the same words: the captions have to carry the ordered
        // spoken text. A caption a creator deliberately reworded is a review question, not a
        // blocker, because the subtitle field is editable (REQ-VQ-05).
        int mismatch = firstMismatch(expected, shown);
        if (mismatch >= 0) {
          findings.add(
              new Finding(
                  "CAPTION_TEXT_MISMATCH",
                  CheckStatus.FAIL,
                  Severity.REVIEW,
                  "scene "
                      + scene.sceneNumber()
                      + " caption word "
                      + (mismatch + 1)
                      + " is \""
                      + shown.get(mismatch)
                      + "\" but the narration says \""
                      + expected.get(mismatch)
                      + "\""));
        }
      }
    }
  }

  /**
   * Index of the first word that differs (case and punctuation ignored), or -1 when ordered-equal.
   */
  private static int firstMismatch(List<String> expected, List<String> shown) {
    for (int index = 0; index < expected.size(); index++) {
      if (!tokenKey(expected.get(index)).equals(tokenKey(shown.get(index)))) {
        return index;
      }
    }
    return -1;
  }

  /** Case- and punctuation-insensitive word identity for the caption/narration comparison. */
  private static String tokenKey(String word) {
    if (word == null) {
      return "";
    }
    StringBuilder key = new StringBuilder(word.length());
    for (int index = 0; index < word.length(); index++) {
      char ch = word.charAt(index);
      if (Character.isLetterOrDigit(ch)) {
        key.append(ch);
      }
    }
    return key.toString().toLowerCase(java.util.Locale.ROOT);
  }

  /**
   * Visual pacing: no picture may be held longer than {@link #MAX_PICTURE_SECONDS}, judged on the
   * duration the picture really has on screen — the narration-aligned duration measured by the
   * renderer when it is known, the authored duration before a render (REQ-VQ-08).
   */
  private static void checkPacing(List<Scene> scenes, List<Finding> findings) {
    for (Scene scene : scenes) {
      BigDecimal duration = scene.effectiveDurationSeconds();
      if (duration != null && duration.compareTo(MAX_PICTURE_SECONDS) > 0) {
        String measured =
            scene.renderedDurationSeconds() != null
                    && scene.durationSeconds() != null
                    && scene.renderedDurationSeconds().compareTo(scene.durationSeconds()) != 0
                ? " (authored "
                    + scene.durationSeconds().stripTrailingZeros().toPlainString()
                    + "s)"
                : "";
        findings.add(
            new Finding(
                "VISUAL_PACING",
                true,
                "scene "
                    + scene.sceneNumber()
                    + " holds one picture for "
                    + duration.stripTrailingZeros().toPlainString()
                    + "s"
                    + measured));
      }
    }
  }

  /**
   * Visual variety: two neighbouring scenes showing the identical still read as a frozen picture.
   * It is a review finding, not a blocker — the creator may have chosen to reuse an asset on
   * purpose — but the first frame has to change with the narration (REQ-VQ-08).
   */
  private static void checkVisualVariety(List<Scene> scenes, List<Finding> findings) {
    String previousKey = null;
    int previousScene = 0;
    for (Scene scene : scenes) {
      String key = scene.visualKey();
      if (key != null && key.equals(previousKey)) {
        findings.add(
            new Finding(
                "VISUAL_REPEATED",
                CheckStatus.FAIL,
                Severity.REVIEW,
                "scene "
                    + scene.sceneNumber()
                    + " shows the same picture as scene "
                    + previousScene
                    + " ("
                    + key
                    + ")"));
      }
      previousKey = key;
      previousScene = scene.sceneNumber();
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
