package com.yippilo.studio.application.video;

import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.domain.video.TransitionKind;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Aligns the scene timeline to the narration track that the renderer mixes over it.
 *
 * <p>Scene durations are authored (or estimated from word counts) while the voiceover is one
 * continuous read of the whole script, so cuts drift behind the spoken audio and the last words can
 * be trimmed away. {@link #align} snaps every planned cut to the nearest speech pause measured in
 * the narration, extends the timeline so the voice is never truncated, and compensates the overlap
 * of cross-fade transitions so the total length still equals the voice length.
 */
public final class NarrationTimeline {

  private static final BigDecimal MIN_VOICE_COVERAGE = new BigDecimal("0.85");
  private static final BigDecimal SNAP_WINDOW_SECONDS = new BigDecimal("2.0");
  private static final BigDecimal MIN_PAUSE_SECONDS = new BigDecimal("0.18");
  private static final BigDecimal MAX_PAUSE_SECONDS = new BigDecimal("2.5");
  private static final BigDecimal MAX_PAUSE_SHARE = new BigDecimal("0.25");
  private static final BigDecimal MIN_SCENE_SECONDS = new BigDecimal("0.5");
  private static final BigDecimal MAX_TRANSITION_SECONDS = new BigDecimal("0.5");
  private static final BigDecimal MIN_TRANSITION_SECONDS = new BigDecimal("0.05");
  private static final int TRANSITION_PASSES = 3;

  private NarrationTimeline() {}

  /**
   * Returns scene durations aligned to the narration. The planned durations are returned unchanged
   * when no narration exists or when the voice is clearly shorter than the authored timeline (the
   * operator's timing then wins).
   */
  public static List<BigDecimal> align(
      List<BigDecimal> plannedDurations,
      List<TransitionKind> transitions,
      BigDecimal narrationSeconds,
      List<MediaRenderer.SpeechPause> pauses) {
    if (plannedDurations == null || plannedDurations.isEmpty()) {
      return plannedDurations;
    }
    List<BigDecimal> planned = rounded(plannedDurations);
    int sceneCount = planned.size();
    if (narrationSeconds == null || narrationSeconds.signum() <= 0) {
      return planned;
    }
    BigDecimal plannedTotal = totalDuration(planned, transitions);
    if (narrationSeconds.compareTo(plannedTotal.multiply(MIN_VOICE_COVERAGE)) < 0) {
      return planned;
    }
    BigDecimal total = plannedTotal.max(narrationSeconds).setScale(3, RoundingMode.HALF_UP);
    List<MediaRenderer.SpeechPause> usable = usablePauses(pauses, narrationSeconds);
    List<BigDecimal> boundaries = plannedBoundaries(planned, transitions);
    List<BigDecimal> cuts = new ArrayList<>(boundaries.size() + 1);
    BigDecimal previous = BigDecimal.ZERO;
    for (int index = 0; index < boundaries.size(); index++) {
      BigDecimal latest =
          total.subtract(MIN_SCENE_SECONDS.multiply(BigDecimal.valueOf(sceneCount - 1 - index)));
      BigDecimal earliest = previous.add(MIN_SCENE_SECONDS);
      BigDecimal candidate = snapToPause(boundaries.get(index), usable);
      if (candidate == null
          || candidate.compareTo(earliest) < 0
          || candidate.compareTo(latest) > 0) {
        candidate = boundaries.get(index).max(earliest);
      }
      if (candidate.compareTo(latest) > 0) {
        candidate = latest;
      }
      candidate = candidate.setScale(3, RoundingMode.HALF_UP);
      cuts.add(candidate);
      previous = candidate;
    }
    cuts.add(total);
    return durationsFromBoundaries(cuts, transitions);
  }

  /** Total timeline length: scene durations minus the overlap each transition consumes. */
  public static BigDecimal totalDuration(
      List<BigDecimal> durations, List<TransitionKind> transitions) {
    BigDecimal total = BigDecimal.ZERO;
    for (int index = 0; index < durations.size(); index++) {
      total = total.add(durations.get(index));
      if (index > 0) {
        total = total.subtract(transitionDuration(index - 1, durations, transitions));
      }
    }
    return total;
  }

  /** Positions where each scene becomes fully visible (one per internal cut). */
  private static List<BigDecimal> plannedBoundaries(
      List<BigDecimal> durations, List<TransitionKind> transitions) {
    List<BigDecimal> boundaries = new ArrayList<>();
    if (durations.size() < 2) {
      return boundaries;
    }
    BigDecimal running = durations.get(0);
    boundaries.add(running);
    for (int index = 2; index < durations.size(); index++) {
      running =
          running
              .add(durations.get(index - 1))
              .subtract(transitionDuration(index - 2, durations, transitions));
      boundaries.add(running);
    }
    return boundaries;
  }

  /**
   * Scene durations that place the fully-visible cuts at {@code cuts} and keep the total length at
   * the last cut even when cross-fade transitions overlap.
   */
  private static List<BigDecimal> durationsFromBoundaries(
      List<BigDecimal> cuts, List<TransitionKind> transitions) {
    int sceneCount = cuts.size();
    BigDecimal[] overlaps = new BigDecimal[Math.max(0, sceneCount - 1)];
    for (int index = 0; index < overlaps.length; index++) {
      overlaps[index] = BigDecimal.ZERO;
    }
    List<BigDecimal> durations = new ArrayList<>(sceneCount);
    for (int pass = 0; pass < TRANSITION_PASSES; pass++) {
      durations = new ArrayList<>(sceneCount);
      durations.add(cuts.get(0));
      for (int index = 1; index < sceneCount; index++) {
        durations.add(cuts.get(index).subtract(cuts.get(index - 1)).add(overlaps[index - 1]));
      }
      for (int index = 0; index < overlaps.length; index++) {
        overlaps[index] = transitionDuration(index, durations, transitions);
      }
    }
    return rounded(durations);
  }

  /** Cross-fade overlap after {@code index}, matching the FFmpeg plan builder's arithmetic. */
  private static BigDecimal transitionDuration(
      int index, List<BigDecimal> durations, List<TransitionKind> transitions) {
    TransitionKind kind =
        transitions == null || index >= transitions.size()
            ? TransitionKind.CUT
            : transitions.get(index);
    if (kind == null || kind == TransitionKind.CUT || index + 1 >= durations.size()) {
      return BigDecimal.ZERO;
    }
    BigDecimal half =
        durations
            .get(index)
            .min(durations.get(index + 1))
            .divide(BigDecimal.valueOf(2), 3, RoundingMode.HALF_UP);
    BigDecimal capped = half.min(MAX_TRANSITION_SECONDS);
    return capped.compareTo(MIN_TRANSITION_SECONDS) < 0 ? MIN_TRANSITION_SECONDS : capped;
  }

  private static BigDecimal snapToPause(
      BigDecimal boundary, List<MediaRenderer.SpeechPause> pauses) {
    BigDecimal best = null;
    BigDecimal bestDistance = null;
    for (MediaRenderer.SpeechPause pause : pauses) {
      BigDecimal point = pause.endSeconds();
      BigDecimal distance = point.subtract(boundary).abs();
      if (distance.compareTo(SNAP_WINDOW_SECONDS) > 0) {
        continue;
      }
      if (bestDistance == null || distance.compareTo(bestDistance) < 0) {
        bestDistance = distance;
        best = point;
      }
    }
    return best;
  }

  private static List<MediaRenderer.SpeechPause> usablePauses(
      List<MediaRenderer.SpeechPause> pauses, BigDecimal narrationSeconds) {
    List<MediaRenderer.SpeechPause> usable = new ArrayList<>();
    if (pauses == null) {
      return usable;
    }
    BigDecimal longest = narrationSeconds.multiply(MAX_PAUSE_SHARE).min(MAX_PAUSE_SECONDS);
    for (MediaRenderer.SpeechPause pause : pauses) {
      if (pause == null || pause.startSeconds() == null || pause.endSeconds() == null) {
        continue;
      }
      BigDecimal length = pause.endSeconds().subtract(pause.startSeconds());
      if (length.compareTo(MIN_PAUSE_SECONDS) < 0 || length.compareTo(longest) > 0) {
        continue;
      }
      if (pause.endSeconds().compareTo(narrationSeconds) > 0) {
        continue;
      }
      usable.add(pause);
    }
    return usable;
  }

  private static List<BigDecimal> rounded(List<BigDecimal> values) {
    List<BigDecimal> result = new ArrayList<>(values.size());
    for (BigDecimal value : values) {
      result.add(value.setScale(3, RoundingMode.HALF_UP));
    }
    return result;
  }
}
