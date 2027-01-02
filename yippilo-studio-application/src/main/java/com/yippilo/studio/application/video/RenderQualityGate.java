package com.yippilo.studio.application.video;

import com.yippilo.studio.domain.video.VideoRender;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Publication gate over the quality report stored on a render (REQ-VQ-09, FR-VID-015).
 *
 * <p>A successful render is not proof of quality approval: the report the renderer computed for
 * exactly that output is. This gate reads the stored report — never a recomputed one — and decides
 * whether the render may be uploaded. It also separates the two rollout states of the plan: in
 * {@link Mode#REPORT_ONLY} the outcome is observed and carried on the decision while publishing
 * behaves as before, and in {@link Mode#BLOCK} an absent, stale, mismatched, incomplete or failed
 * report holds the video for review instead of publishing it.
 *
 * <p>An unknown is never a pass: a report that does not carry every required post-render check (for
 * example a legacy render, or a report written by an older check version) is treated as unresolved.
 */
public final class RenderQualityGate {

  /** Rollout state of the gate: observe only, or enforce. */
  public enum Mode {
    REPORT_ONLY,
    BLOCK
  }

  /**
   * The decision for one render. {@code holding} is what the enforcing gate would do; {@code
   * allowed} is what the configured mode permits now.
   */
  public record Decision(boolean allowed, boolean holding, String code, String detail) {

    public Decision {
      code = code == null ? "" : code;
      detail = detail == null ? "" : detail;
    }
  }

  /** Checks a post-render report must carry, and pass, before it may authorize a publish. */
  public static final List<String> REQUIRED_CHECKS =
      List.of(
          RenderQualityCheck.CHECK_TIMELINE,
          RenderQualityCheck.CHECK_CAPTION_TIMING,
          RenderQualityCheck.CHECK_CAPTION_TEXT,
          RenderQualityCheck.CHECK_VISUAL_PACING,
          RenderQualityCheck.CHECK_VISUAL_VARIETY,
          RenderQualityCheck.CHECK_IMAGE_ORIENTATION,
          RenderQualityCheck.CHECK_AUDIO_NARRATION,
          RenderQualityCheck.CHECK_CAPTION_WINDOWS,
          RenderQualityCheck.CHECK_RENDER_OUTPUT);

  private final Supplier<Mode> mode;

  public RenderQualityGate(Mode mode) {
    this.mode = () -> mode == null ? Mode.REPORT_ONLY : mode;
  }

  public RenderQualityGate(Supplier<Mode> mode) {
    this.mode = java.util.Objects.requireNonNull(mode);
  }

  /** Gate that only observes quality reports (the first rollout state). */
  public static RenderQualityGate reportOnly() {
    return new RenderQualityGate(Mode.REPORT_ONLY);
  }

  /** Gate that holds publishing when the report is absent, unknown or failed. */
  public static RenderQualityGate blocking() {
    return new RenderQualityGate(Mode.BLOCK);
  }

  public Mode mode() {
    return java.util.Objects.requireNonNull(mode.get());
  }

  public boolean enforcing() {
    return mode() == Mode.BLOCK;
  }

  /** Evaluates the report stored on one render attempt. */
  public Decision check(VideoRender render) {
    if (render == null) {
      return decide("RENDER_QUALITY_REPORT_MISSING", "the render attempt was not found");
    }
    return check(render.qualityReport(), render.id() == null ? null : render.id().toString());
  }

  /**
   * Evaluates a stored report map. {@code renderId} is the render the caller is about to publish: a
   * report bound to a different render cannot authorize it.
   */
  public Decision check(Map<String, Object> report, String renderId) {
    if (report == null || report.isEmpty()) {
      return decide(
          "RENDER_QUALITY_REPORT_MISSING", "the render carries no quality report to approve");
    }
    Object version = report.get("checkVersion");
    if (!RenderQualityCheck.CHECK_VERSION.equals(String.valueOf(version))) {
      return decide(
          "RENDER_QUALITY_REPORT_STALE",
          "the quality report was produced by check version "
              + (version == null ? "(none)" : version)
              + "; re-render to evaluate the current checks");
    }
    Object boundRender = report.get("renderId");
    if (renderId != null && boundRender != null && !renderId.equals(String.valueOf(boundRender))) {
      return decide(
          "RENDER_QUALITY_REPORT_MISMATCH",
          "the quality report belongs to a different render than the one being published");
    }
    List<String> missing = missingChecks(report.get("checks"));
    if (!missing.isEmpty()) {
      return decide(
          "RENDER_QUALITY_INCOMPLETE",
          "the quality report is missing required check(s): " + String.join(", ", missing));
    }
    List<String> blockingCodes = blockingCodes(report.get("findings"));
    if (!blockingCodes.isEmpty()) {
      return decide(
          "RENDER_QUALITY_BLOCKED",
          "the quality gate blocked this render: " + String.join(", ", blockingCodes));
    }
    return new Decision(true, false, "RENDER_QUALITY_OK", "the quality report passed");
  }

  private Decision decide(String code, String detail) {
    boolean allowed = mode() == Mode.REPORT_ONLY;
    return new Decision(allowed, true, code, detail);
  }

  /**
   * The codes that hold one stored report, comma-joined for an override record: the blocking
   * finding codes, or the gate's own code when the report itself is unusable (missing, stale,
   * incomplete). Never empty — an override always says what it overrode (REQ-VQ-09, P3.3).
   */
  public static String holdingCodes(Map<String, Object> report) {
    List<String> codes = blockingCodes(report == null ? null : report.get("findings"));
    if (!codes.isEmpty()) {
      return String.join(",", codes.stream().distinct().toList());
    }
    if (report == null || report.isEmpty()) {
      return "RENDER_QUALITY_REPORT_MISSING";
    }
    if (!RenderQualityCheck.CHECK_VERSION.equals(String.valueOf(report.get("checkVersion")))) {
      return "RENDER_QUALITY_REPORT_STALE";
    }
    List<String> missing = missingChecks(report.get("checks"));
    return missing.isEmpty() ? "RENDER_QUALITY_OK" : "RENDER_QUALITY_INCOMPLETE";
  }

  private static List<String> missingChecks(Object checks) {
    List<String> present = new ArrayList<>();
    if (checks instanceof List<?> list) {
      for (Object item : list) {
        if (item != null) {
          present.add(String.valueOf(item));
        }
      }
    }
    List<String> missing = new ArrayList<>();
    for (String required : REQUIRED_CHECKS) {
      if (!present.contains(required)) {
        missing.add(required);
      }
    }
    return missing;
  }

  private static List<String> blockingCodes(Object findings) {
    List<String> codes = new ArrayList<>();
    if (findings instanceof List<?> list) {
      for (Object item : list) {
        if (item instanceof Map<?, ?> finding
            && Boolean.TRUE.equals(finding.get("blocking"))
            && finding.get("code") != null) {
          codes.add(String.valueOf(finding.get("code")));
        }
      }
    }
    return codes;
  }
}
