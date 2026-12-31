package com.yippilo.studio.application.media;

import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.WordTiming;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes the narration word timings kept on the narration asset version metadata
 * (FR-VID-007).
 *
 * <p>The timings are produced once — transcribe the generated narration, align the words with the
 * script through {@link ForcedAligner} — and stored with the asset version, so every re-render is
 * free and identical without paying for another transcription. A render without stored timings
 * falls back to estimated timing and is marked "timing estimated".
 */
public final class NarrationTimings {

  /** Metadata key holding the aligned word timings. */
  public static final String METADATA_KEY = "wordTimings";

  /** Metadata key recording how much of the script the transcript matched (0..1). */
  public static final String MATCH_RATE_KEY = "wordTimingMatchRate";

  /**
   * Metadata key recording why word timings could not be stored (no transcription route, a model
   * without word timestamps, a low match rate). Renders still fall back to estimated timing; the
   * quality gate quotes the reason so the operator knows what to fix.
   */
  public static final String ISSUE_KEY = "wordTimingIssue";

  private NarrationTimings() {}

  /** Stores aligned word timings on narration version metadata. */
  public static void write(
      Map<String, Object> metadata, ForcedAligner.Alignment alignment, String text) {
    List<Map<String, Object>> words = new ArrayList<>(alignment.words().size());
    for (WordTiming timing : alignment.words()) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("word", timing.word());
      entry.put("startMs", timing.startMs());
      entry.put("endMs", timing.endMs());
      words.add(entry);
    }
    metadata.put(METADATA_KEY, words);
    metadata.put(MATCH_RATE_KEY, alignment.matchRate());
    metadata.remove(ISSUE_KEY);
    if (text != null) {
      metadata.put("wordTimingText", text);
    }
  }

  /** Records why word timings are missing and clears any timings left from an earlier attempt. */
  public static void recordIssue(Map<String, Object> metadata, String reason) {
    if (metadata == null || reason == null || reason.isBlank()) {
      return;
    }
    metadata.remove(METADATA_KEY);
    metadata.remove(MATCH_RATE_KEY);
    metadata.put(ISSUE_KEY, reason.strip());
  }

  /** Why word timings are missing, or null when none was recorded. */
  public static String issue(Map<String, Object> metadata) {
    if (metadata == null) {
      return null;
    }
    Object raw = metadata.get(ISSUE_KEY);
    return raw == null ? null : raw.toString();
  }

  /** Aligned word timings stored on narration version metadata; empty when none were stored. */
  public static List<WordTiming> read(Map<String, Object> metadata) {
    if (metadata == null) {
      return List.of();
    }
    Object raw = metadata.get(METADATA_KEY);
    if (!(raw instanceof List<?> list) || list.isEmpty()) {
      return List.of();
    }
    List<WordTiming> words = new ArrayList<>(list.size());
    for (Object item : list) {
      if (!(item instanceof Map<?, ?> map)) {
        continue;
      }
      Object word = map.get("word");
      Integer start = intValue(map.get("startMs"));
      Integer end = intValue(map.get("endMs"));
      if (word == null || start == null || end == null) {
        continue;
      }
      words.add(new WordTiming(word.toString(), start, end));
    }
    return words;
  }

  /** The narration text the stored timings were aligned to, or null when unknown. */
  public static String alignedText(Map<String, Object> metadata) {
    if (metadata == null) {
      return null;
    }
    Object raw = metadata.get("wordTimingText");
    return raw == null ? null : raw.toString();
  }

  private static Integer intValue(Object value) {
    if (value instanceof Number number) {
      return number.intValue();
    }
    if (value instanceof String text && !text.isBlank()) {
      try {
        return Integer.parseInt(text.trim());
      } catch (NumberFormatException ignored) {
        return null;
      }
    }
    return null;
  }
}
