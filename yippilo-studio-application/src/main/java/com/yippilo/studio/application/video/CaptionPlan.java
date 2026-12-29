package com.yippilo.studio.application.video;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits a scene's subtitle text into short, timed caption cues (FR-VID-007).
 *
 * <p>Short-form captions have to change every few seconds and stay readable on a phone: each cue is
 * at most {@value #MAX_CUE_WORDS} words / {@value #MAX_CUE_CHARS} characters, breaks on sentence
 * and clause boundaries, never splits a word and never drops text. Cue windows are spread across
 * the scene duration in proportion to the text each cue carries, so captions track the narration
 * instead of freezing one block for the whole scene.
 */
public final class CaptionPlan {

  /** One timed caption: the text and its window inside the scene, in seconds. */
  public record Cue(String text, BigDecimal startSeconds, BigDecimal endSeconds) {}

  private static final int MAX_CUE_CHARS = 52;
  private static final int MAX_CUE_WORDS = 9;
  private static final int SHORT_CUE_WORDS = 3;
  private static final int MERGE_SLACK = 16;
  private static final String CLAUSE_BREAKS = ",;:—–";

  private CaptionPlan() {}

  /** Builds timed cues for one scene; a blank subtitle yields no cues. */
  public static List<Cue> cues(String subtitle, BigDecimal sceneDurationSeconds) {
    List<String> texts = split(subtitle);
    if (texts.isEmpty() || sceneDurationSeconds == null || sceneDurationSeconds.signum() <= 0) {
      return List.of();
    }
    double total = sceneDurationSeconds.doubleValue();
    double totalWeight = 0;
    double[] weights = new double[texts.size()];
    for (int index = 0; index < texts.size(); index++) {
      weights[index] = Math.max(14, texts.get(index).length());
      totalWeight += weights[index];
    }
    List<Cue> cues = new ArrayList<>(texts.size());
    double cursor = 0;
    for (int index = 0; index < texts.size(); index++) {
      double end =
          index == texts.size() - 1 ? total : cursor + total * weights[index] / totalWeight;
      BigDecimal start = seconds(cursor);
      BigDecimal finish = index == texts.size() - 1 ? seconds(total) : seconds(end);
      if (finish.compareTo(start) <= 0) {
        finish = seconds(Math.min(total, cursor + 0.2));
      }
      cues.add(new Cue(texts.get(index), start, finish));
      cursor = finish.doubleValue();
    }
    return cues;
  }

  /** Splits subtitle text into cue-sized chunks, preserving every word. */
  public static List<String> split(String subtitle) {
    List<String> cues = new ArrayList<>();
    if (subtitle == null || subtitle.isBlank()) {
      return cues;
    }
    String normalized = subtitle.strip().replaceAll("\\s+", " ");
    for (String sentence : sentences(normalized)) {
      addChunks(cues, sentence);
    }
    mergeShortCues(cues);
    return cues;
  }

  private static List<String> sentences(String text) {
    List<String> sentences = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (int index = 0; index < text.length(); index++) {
      char ch = text.charAt(index);
      current.append(ch);
      if (ch == '.' || ch == '!' || ch == '?' || ch == '…') {
        char next = index + 1 < text.length() ? text.charAt(index + 1) : ' ';
        boolean decimal =
            ch == '.'
                && index > 0
                && index + 1 < text.length()
                && Character.isDigit(text.charAt(index - 1))
                && Character.isDigit(next);
        if (!decimal && Character.isWhitespace(next)) {
          // Keep a closing quote or bracket with the sentence it terminates.
          while (index + 1 < text.length() && isClosing(text.charAt(index + 1))) {
            current.append(text.charAt(++index));
          }
          sentences.add(current.toString().strip());
          current.setLength(0);
        }
      }
    }
    String tail = current.toString().strip();
    if (!tail.isEmpty()) {
      sentences.add(tail);
    }
    return sentences;
  }

  private static boolean isClosing(char ch) {
    return ch == '"' || ch == ')' || ch == ']' || ch == '”' || ch == '’';
  }

  private static void addChunks(List<String> cues, String sentence) {
    if (fits(sentence)) {
      cues.add(sentence);
      return;
    }
    for (String clause : clauses(sentence)) {
      if (fits(clause)) {
        cues.add(clause);
      } else {
        splitByWords(cues, clause);
      }
    }
  }

  /** Splits a sentence on clause punctuation, keeping the punctuation with its clause. */
  private static List<String> clauses(String sentence) {
    List<String> clauses = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (int index = 0; index < sentence.length(); index++) {
      char ch = sentence.charAt(index);
      current.append(ch);
      boolean dashBreak = (ch == '—' || ch == '–') && current.length() > 1;
      boolean punctBreak = CLAUSE_BREAKS.indexOf(ch) >= 0 && !dashBreak;
      boolean spacedBreak =
          punctBreak
              && index + 1 < sentence.length()
              && Character.isWhitespace(sentence.charAt(index + 1));
      if (dashBreak || spacedBreak) {
        clauses.add(current.toString().strip());
        current.setLength(0);
      }
    }
    String tail = current.toString().strip();
    if (!tail.isEmpty()) {
      clauses.add(tail);
    }
    return clauses;
  }

  private static boolean fits(String text) {
    return text.length() <= MAX_CUE_CHARS && words(text) <= MAX_CUE_WORDS;
  }

  private static int words(String text) {
    return text.isBlank() ? 0 : text.trim().split("\\s+").length;
  }

  private static void splitByWords(List<String> cues, String text) {
    StringBuilder current = new StringBuilder();
    for (String word : text.trim().split("\\s+")) {
      if (current.length() == 0) {
        current.append(word);
        continue;
      }
      String candidate = current + " " + word;
      if (!fits(candidate)) {
        cues.add(current.toString());
        current.setLength(0);
        current.append(word);
      } else {
        current.setLength(0);
        current.append(candidate);
      }
    }
    if (current.length() > 0) {
      cues.add(current.toString());
    }
  }

  /**
   * Folds a very short cue (an orphaned word or two after a clause break) into its neighbour when
   * the merged line still reads comfortably, so captions do not flash a single stray word.
   */
  private static void mergeShortCues(List<String> cues) {
    for (int index = cues.size() - 1; index >= 0; index--) {
      String cue = cues.get(index);
      if (words(cue) > SHORT_CUE_WORDS) {
        continue;
      }
      if (index > 0 && (cues.get(index - 1) + " " + cue).length() <= MAX_CUE_CHARS + MERGE_SLACK) {
        cues.set(index - 1, cues.get(index - 1) + " " + cue);
        cues.remove(index);
      } else if (index == 0
          && cues.size() > 1
          && (cue + " " + cues.get(1)).length() <= MAX_CUE_CHARS + MERGE_SLACK) {
        cues.set(0, cue + " " + cues.get(1));
        cues.remove(1);
      }
    }
  }

  private static BigDecimal seconds(double value) {
    return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP);
  }
}
