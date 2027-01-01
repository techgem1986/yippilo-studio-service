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
 * be trimmed away. {@link #align} scales the planned timeline to the measured narration length in
 * both directions, snaps every planned cut to the nearest speech pause measured in the narration,
 * extends the timeline so the voice is never truncated, and compensates the overlap of cross-fade
 * transitions so the total length still equals the voice length.
 *
 * <p>When real word timings are available ({@link #alignToCuts}) the first word of each shot is the
 * cut: no pause guessing is involved and every picture changes with the words it belongs to.
 */
public final class NarrationTimeline {

  /** Longest distance a planned cut may travel to land on a measured speech pause. */
  static final BigDecimal SNAP_WINDOW_SECONDS = new BigDecimal("0.8");

  private static final BigDecimal MIN_PAUSE_SECONDS = new BigDecimal("0.18");
  private static final BigDecimal MAX_PAUSE_SECONDS = new BigDecimal("2.5");
  private static final BigDecimal MAX_PAUSE_SHARE = new BigDecimal("0.25");
  private static final BigDecimal MIN_SCENE_SECONDS = new BigDecimal("0.5");
  private static final BigDecimal MAX_TRANSITION_SECONDS = new BigDecimal("0.5");
  private static final BigDecimal MIN_TRANSITION_SECONDS = new BigDecimal("0.05");
  private static final int TRANSITION_PASSES = 3;

  private NarrationTimeline() {}

  /**
   * Returns scene durations aligned to the narration. Planned durations are the fallback when no
   * narration exists; with a voiceover the timeline always ends exactly with the voice, whatever
   * the voice length is (longer or shorter than planned), and the extra or missing time is spread
   * across the scenes in proportion to their planned length instead of piling up on the last one.
   */
  public static List<BigDecimal> align(
      List<BigDecimal> plannedDurations,
      List<TransitionKind> transitions,
      BigDecimal narrationSeconds,
      List<MediaRenderer.SpeechPause> pauses) {
    return align(plannedDurations, transitions, narrationSeconds, pauses, null);
  }

  /**
   * Aligns using measured cut points (the start of the first word of each shot) when they are
   * known. Cuts are clamped so no scene drops below {@link #MIN_SCENE_SECONDS}; without cuts the
   * planned boundaries are scaled to the voice and snapped to pauses.
   */
  public static List<BigDecimal> align(
      List<BigDecimal> plannedDurations,
      List<TransitionKind> transitions,
      BigDecimal narrationSeconds,
      List<MediaRenderer.SpeechPause> pauses,
      List<BigDecimal> cutSeconds) {
    if (plannedDurations == null || plannedDurations.isEmpty()) {
      return plannedDurations;
    }
    List<BigDecimal> planned = rounded(plannedDurations);
    int sceneCount = planned.size();
    if (narrationSeconds == null || narrationSeconds.signum() <= 0) {
      return planned;
    }
    BigDecimal plannedTotal = totalDuration(planned, transitions);
    if (plannedTotal.signum() <= 0) {
      return planned;
    }
    BigDecimal total = narrationSeconds.setScale(3, RoundingMode.HALF_UP);
    List<MediaRenderer.SpeechPause> usable = usablePauses(pauses, narrationSeconds);
    List<BigDecimal> boundaries = scaledBoundaries(planned, transitions, plannedTotal, total);
    boolean useCuts = cutSeconds != null && cutSeconds.size() == sceneCount - 1;
    List<BigDecimal> cuts = new ArrayList<>(sceneCount);
    BigDecimal previous = BigDecimal.ZERO;
    for (int index = 0; index < sceneCount - 1; index++) {
      BigDecimal latest =
          total.subtract(MIN_SCENE_SECONDS.multiply(BigDecimal.valueOf(sceneCount - 1 - index)));
      BigDecimal earliest = previous.add(MIN_SCENE_SECONDS);
      BigDecimal candidate =
          useCuts ? cutSeconds.get(index) : snapToPause(boundaries.get(index), usable);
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

  /**
   * Planned cut positions stretched (or compressed) to the measured narration length. Scaling in
   * both directions is what stops the drift: before this, a voice longer than the estimate pushed
   * only the last scene and a shorter voice kept the authored timing.
   */
  private static List<BigDecimal> scaledBoundaries(
      List<BigDecimal> planned,
      List<TransitionKind> transitions,
      BigDecimal plannedTotal,
      BigDecimal total) {
    BigDecimal scale = total.divide(plannedTotal, 12, RoundingMode.HALF_UP);
    List<BigDecimal> scaled = new ArrayList<>();
    for (BigDecimal boundary : plannedBoundaries(planned, transitions)) {
      scaled.add(boundary.multiply(scale).setScale(3, RoundingMode.HALF_UP));
    }
    return scaled;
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
   * Output-time position where each scene becomes fully visible, using exactly the arithmetic the
   * FFmpeg command builder uses for its {@code xfade} offsets and overlaps: scene {@code i} starts
   * at the sum of the earlier durations minus the overlaps the earlier transitions consume. Cut
   * transitions consume nothing; a cross-fade of {@code td} seconds makes the next scene visible
   * {@code td} seconds before the previous one has finished.
   *
   * <p>Captions, cuts and narration have to be placed on this one clock: a scene's captions may not
   * run past the moment the next scene becomes visible (REQ-VQ-06).
   */
  public static List<BigDecimal> sceneStarts(
      List<BigDecimal> durations, List<TransitionKind> transitions) {
    if (durations == null || durations.isEmpty()) {
      return List.of();
    }
    List<BigDecimal> rounded = rounded(durations);
    List<BigDecimal> starts = new ArrayList<>(rounded.size());
    BigDecimal running = BigDecimal.ZERO;
    for (int index = 0; index < rounded.size(); index++) {
      starts.add(running.setScale(3, RoundingMode.HALF_UP));
      if (index + 1 < rounded.size()) {
        running =
            running
                .add(rounded.get(index))
                .subtract(transitionDuration(index, rounded, transitions));
      }
    }
    return starts;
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
