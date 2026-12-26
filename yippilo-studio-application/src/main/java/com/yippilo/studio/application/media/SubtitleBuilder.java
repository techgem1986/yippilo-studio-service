package com.yippilo.studio.application.media;

import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.TranscriptionSegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Builds subtitle tracks (FR-MEDIA-007). Provider transcription segments are used verbatim when
 * present; otherwise the narration text is split into cues at sentence boundaries with timing
 * estimated at ~150 words per minute (2.5 words/second), the same rate used for script durations.
 */
public final class SubtitleBuilder {

  /** One timed subtitle cue. */
  public record Cue(int index, int startMs, int endMs, String text) {}

  private static final double WORDS_PER_SECOND = 2.5;
  private static final int MIN_CUE_MS = 1200;
  private static final int MAX_CUE_CHARS = 84;

  private SubtitleBuilder() {}

  public static String toSrt(List<Cue> cues) {
    StringBuilder out = new StringBuilder();
    for (Cue cue : cues) {
      out.append(cue.index())
          .append('\n')
          .append(formatTimestamp(cue.startMs(), true))
          .append(" --> ")
          .append(formatTimestamp(cue.endMs(), true))
          .append('\n')
          .append(cue.text())
          .append("\n\n");
    }
    return out.toString();
  }

  public static String toVtt(List<Cue> cues) {
    StringBuilder out = new StringBuilder("WEBVTT\n\n");
    for (Cue cue : cues) {
      out.append(cue.index())
          .append('\n')
          .append(formatTimestamp(cue.startMs(), false))
          .append(" --> ")
          .append(formatTimestamp(cue.endMs(), false))
          .append('\n')
          .append(cue.text())
          .append("\n\n");
    }
    return out.toString();
  }

  public static List<Cue> fromText(String text) {
    return cuesFromChunks(chunkSentences(text));
  }

  public static List<Cue> fromTranscription(
      List<TranscriptionSegment> segments, String transcript) {
    List<Cue> cues = new ArrayList<>();
    if (segments != null) {
      int index = 0;
      for (TranscriptionSegment segment : segments) {
        if (segment == null || segment.text() == null || segment.text().isBlank()) {
          continue;
        }
        int start = Math.max(0, segment.startMs());
        int end = Math.max(start + MIN_CUE_MS, segment.endMs());
        index++;
        cues.add(new Cue(index, start, end, segment.text().strip()));
      }
    }
    if (!cues.isEmpty()) {
      return cues;
    }
    return fromText(transcript);
  }

  private static List<String> chunkSentences(String text) {
    List<String> sentences = new ArrayList<>();
    if (text == null || text.isBlank()) {
      return sentences;
    }
    String normalized = text.replaceAll("\\s+", " ").strip();
    StringBuilder current = new StringBuilder();
    for (int index = 0; index < normalized.length(); index++) {
      char ch = normalized.charAt(index);
      current.append(ch);
      boolean terminal = ch == '.' || ch == '!' || ch == '?';
      if (terminal
          && (index + 1 >= normalized.length()
              || Character.isWhitespace(normalized.charAt(index + 1)))) {
        addChunks(sentences, current.toString().strip());
        current.setLength(0);
      }
    }
    if (!current.toString().isBlank()) {
      addChunks(sentences, current.toString().strip());
    }
    return sentences;
  }

  /** Splits a long sentence into readable cue-sized chunks on word boundaries. */
  private static void addChunks(List<String> out, String sentence) {
    if (sentence.isEmpty()) {
      return;
    }
    if (sentence.length() <= MAX_CUE_CHARS) {
      out.add(sentence);
      return;
    }
    StringBuilder chunk = new StringBuilder();
    for (String word : sentence.split(" ")) {
      if (chunk.length() > 0 && chunk.length() + 1 + word.length() > MAX_CUE_CHARS) {
        out.add(chunk.toString().strip());
        chunk.setLength(0);
      }
      if (chunk.length() > 0) {
        chunk.append(' ');
      }
      chunk.append(word);
    }
    if (chunk.length() > 0) {
      out.add(chunk.toString().strip());
    }
  }

  private static List<Cue> cuesFromChunks(List<String> chunks) {
    List<Cue> cues = new ArrayList<>();
    long cursorMs = 0;
    int index = 0;
    for (String chunk : chunks) {
      int words = chunk.isBlank() ? 0 : chunk.split("\\s+").length;
      int duration = (int) Math.max(MIN_CUE_MS, Math.round(words / WORDS_PER_SECOND * 1000.0));
      index++;
      cues.add(new Cue(index, (int) cursorMs, (int) (cursorMs + duration), chunk));
      cursorMs += duration;
    }
    return cues;
  }

  private static String formatTimestamp(int millis, boolean comma) {
    long total = Math.max(0, millis);
    long hours = total / 3_600_000L;
    long minutes = (total % 3_600_000L) / 60_000L;
    long seconds = (total % 60_000L) / 1000L;
    long ms = total % 1000L;
    return String.format(
        Locale.ROOT, "%02d:%02d:%02d%s%03d", hours, minutes, seconds, comma ? "," : ".", ms);
  }
}
