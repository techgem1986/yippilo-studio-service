package com.yippilo.studio.application.video;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits a scene's subtitle text into short, timed caption cues (FR-VID-007).
 *
 * <p>Short-form captions have to change every few seconds and stay readable on a phone: each cue
 * breaks on sentence and clause boundaries, never splits a word and never drops text. Whether a cue
 * fits is decided by the renderer ({@link FitCheck}) — the cue is measured with the real caption
 * font and frame width, so a cue that would need more than the allowed lines is split into two cues
 * instead of being ellipsized. Cue windows are spread across the scene duration in proportion to
 * the text each cue carries, or taken from measured word timings when available. A word-timed cue
 * ends on the start of the next cue's first word and the last cue of a scene ends a bounded {@link
 * #READING_HOLD_SECONDS reading time} after its last word — never at the scene end, which the
 * renderer stretches by the cross-fade overlap.
 */
public final class CaptionPlan {

  /** One spoken word with its window inside the scene, in seconds. */
  public record Word(String text, BigDecimal startSeconds, BigDecimal endSeconds) {

    public Word {
      text = text == null ? "" : text;
    }
  }

  /** One timed caption: the text and its window inside the scene, in seconds. */
  public record Cue(String text, BigDecimal startSeconds, BigDecimal endSeconds, List<Word> words) {

    public Cue {
      words = words == null ? List.of() : List.copyOf(words);
    }

    /** Cue without per-word timings (used when only the cue window is known). */
    public Cue(String text, BigDecimal startSeconds, BigDecimal endSeconds) {
      this(text, startSeconds, endSeconds, List.of());
    }
  }

  /** Decides whether a cue text fits the caption frame in the allowed number of lines. */
  @FunctionalInterface
  public interface FitCheck {
    boolean fits(String text);
  }

  /** 2–5 words per cue keeps captions readable and changes them with the voice. */
  private static final int MAX_CUE_CHARS = 34;

  private static final int MAX_CUE_WORDS = 5;
  private static final int SHORT_CUE_WORDS = 1;
  private static final String CLAUSE_BREAKS = ",;:—–";

  /**
   * Longest time a caption stays on screen after its last spoken word: a caption is read while it
   * is spoken and for a moment after, never over the transition tail of the next picture. Without
   * this bound a word-timed cue stretched to the scene end, and because the renderer extends a
   * scene's duration by its transition overlap, the last cue of one scene overlapped the first cue
   * of the next one (REQ-VQ-05, REQ-VQ-06).
   */
  public static final BigDecimal READING_HOLD_SECONDS = new BigDecimal("1.000");

  /** Character/word budget used when no renderer measurement was supplied. */
  public static final FitCheck DEFAULT_FIT =
      text -> text.length() <= MAX_CUE_CHARS && words(text) <= MAX_CUE_WORDS;

  private CaptionPlan() {}

  /** Builds timed cues for one scene using the default character/word budget. */
  public static List<Cue> cues(String subtitle, BigDecimal sceneDurationSeconds) {
    return cues(subtitle, sceneDurationSeconds, DEFAULT_FIT, null);
  }

  /**
   * Builds timed cues for one scene using a measured fit check, and optionally word timings (in
   * seconds from the start of the scene) so every cue starts on its first spoken word.
   */
  public static List<Cue> cues(
      String subtitle,
      BigDecimal sceneDurationSeconds,
      FitCheck fit,
      List<BigDecimal> wordStartSeconds) {
    FitCheck measure = fit == null ? DEFAULT_FIT : fit;
    List<String> texts = split(subtitle, measure);
    if (texts.isEmpty() || sceneDurationSeconds == null || sceneDurationSeconds.signum() <= 0) {
      return List.of();
    }
    List<Cue> timed = timedFromWords(texts, sceneDurationSeconds, wordStartSeconds);
    if (timed != null) {
      return timed;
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

  /**
   * Cue windows from measured word times: cue start = its first word, cue end = the next cue's
   * first word (or the scene end) so captions never gap and never lead the voice.
   */
  private static List<Cue> timedFromWords(
      List<String> texts, BigDecimal sceneDurationSeconds, List<BigDecimal> wordStartSeconds) {
    if (wordStartSeconds == null) {
      return null;
    }
    int totalWords = 0;
    for (String text : texts) {
      totalWords += words(text);
    }
    if (totalWords == 0 || wordStartSeconds.size() < totalWords) {
      return null;
    }
    double sceneEnd = sceneDurationSeconds.doubleValue();
    double hold = READING_HOLD_SECONDS.doubleValue();
    List<Cue> cues = new ArrayList<>(texts.size());
    int cursor = 0;
    for (int index = 0; index < texts.size(); index++) {
      String text = texts.get(index);
      int length = words(text);
      double startValue =
          Math.min(Math.max(wordStartSeconds.get(cursor).doubleValue(), 0), sceneEnd);
      // A cue ends on the next cue's first spoken word; the last cue is held for a bounded reading
      // time after its own last word instead of running to the scene end, which the renderer
      // stretches by the cross-fade overlap and which the next scene's first cue starts inside.
      double ceiling =
          cursor + length < wordStartSeconds.size()
              ? wordStartSeconds.get(cursor + length).doubleValue()
              : wordStartSeconds.get(cursor + length - 1).doubleValue() + hold;
      double finishValue = Math.min(Math.max(ceiling, startValue + 0.05), sceneEnd);
      cues.add(
          new Cue(
              text,
              seconds(startValue),
              seconds(finishValue),
              wordsFromTimings(text, cursor, length, wordStartSeconds, finishValue)));
      cursor += length;
    }
    return cues;
  }

  /** Per-word windows for a cue built from measured word starts (active-word highlighting). */
  private static List<Word> wordsFromTimings(
      String cueText,
      int offset,
      int length,
      List<BigDecimal> wordStartSeconds,
      double cueEndSeconds) {
    String[] tokens = cueText.strip().split("\\s+");
    List<Word> result = new ArrayList<>(tokens.length);
    for (int index = 0; index < tokens.length; index++) {
      int wordIndex = offset + index;
      double start = Math.min(wordStartSeconds.get(wordIndex).doubleValue(), cueEndSeconds);
      double end =
          index + 1 < tokens.length
              ? Math.min(wordStartSeconds.get(wordIndex + 1).doubleValue(), cueEndSeconds)
              : cueEndSeconds;
      if (end <= start) {
        end = Math.min(cueEndSeconds, start + 0.05);
      }
      result.add(new Word(tokens[index], seconds(start), seconds(Math.max(end, start))));
    }
    return result;
  }

  /** Splits subtitle text into cue-sized chunks, preserving every word (default budget). */
  public static List<String> split(String subtitle) {
    return split(subtitle, DEFAULT_FIT);
  }

  /**
   * Word-by-word captions (the chosen {@code WORD_BY_WORD} style): one cue per spoken word, timed
   * from the measured word starts when available and otherwise spread proportionally to word
   * length. A word that does not fit the frame is emitted anyway — the renderer shrinks its font
   * rather than dropping it.
   */
  public static List<Cue> wordCues(
      String subtitle, BigDecimal sceneDurationSeconds, List<BigDecimal> wordStartSeconds) {
    if (subtitle == null
        || subtitle.isBlank()
        || sceneDurationSeconds == null
        || sceneDurationSeconds.signum() <= 0) {
      return List.of();
    }
    String normalized = subtitle.strip().replaceAll("\\s+", " ");
    List<String> words = new ArrayList<>(List.of(normalized.split("\\s+")));
    if (words.isEmpty()) {
      return List.of();
    }
    double sceneEnd = sceneDurationSeconds.doubleValue();
    int totalChars = 0;
    for (String word : words) {
      totalChars += Math.max(1, word.length());
    }
    boolean timed = wordStartSeconds != null && wordStartSeconds.size() >= words.size();
    double hold = READING_HOLD_SECONDS.doubleValue();
    List<Cue> cues = new ArrayList<>(words.size());
    double cursor = 0;
    for (int index = 0; index < words.size(); index++) {
      double startValue;
      double endValue;
      if (timed) {
        startValue = Math.max(0, Math.min(wordStartSeconds.get(index).doubleValue(), sceneEnd));
        // The spoken word owns the frame until the next word; the last word is held for the
        // bounded reading time rather than until the (transition-extended) scene end.
        double next =
            index + 1 < words.size()
                ? wordStartSeconds.get(index + 1).doubleValue()
                : startValue + hold;
        endValue = Math.min(Math.max(next, startValue + 0.05), sceneEnd);
      } else {
        double span = sceneEnd * Math.max(1, words.get(index).length()) / totalChars;
        startValue = cursor;
        endValue = index == words.size() - 1 ? sceneEnd : Math.min(sceneEnd, cursor + span);
        cursor = endValue;
      }
      cues.add(new Cue(words.get(index), seconds(startValue), seconds(endValue)));
    }
    return cues;
  }

  /**
   * Splits subtitle text into chunks that fit the caption frame, preserving every word. A chunk the
   * renderer cannot fit in the allowed lines is split further instead of being ellipsized.
   */
  public static List<String> split(String subtitle, FitCheck fit) {
    FitCheck measure = fit == null ? DEFAULT_FIT : fit;
    List<String> cues = new ArrayList<>();
    if (subtitle == null || subtitle.isBlank()) {
      return cues;
    }
    String normalized = subtitle.strip().replaceAll("\\s+", " ");
    for (String sentence : sentences(normalized)) {
      addChunks(cues, sentence, measure);
    }
    mergeShortCues(cues, measure);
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

  private static void addChunks(List<String> cues, String sentence, FitCheck fit) {
    if (fits(sentence, fit)) {
      cues.add(sentence);
      return;
    }
    for (String clause : clauses(sentence)) {
      if (fits(clause, fit)) {
        cues.add(clause);
      } else {
        splitByWords(cues, clause, fit);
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

  private static boolean fits(String text, FitCheck fit) {
    return text.length() <= MAX_CUE_CHARS && words(text) <= MAX_CUE_WORDS && fit.fits(text);
  }

  private static int words(String text) {
    return text.isBlank() ? 0 : text.trim().split("\\s+").length;
  }

  private static void splitByWords(List<String> cues, String text, FitCheck fit) {
    StringBuilder current = new StringBuilder();
    for (String word : text.trim().split("\\s+")) {
      if (current.length() == 0) {
        current.append(word);
        continue;
      }
      String candidate = current + " " + word;
      if (!fits(candidate, fit)) {
        addBalanced(cues, current.toString(), fit);
        current.setLength(0);
        current.append(word);
      } else {
        current.setLength(0);
        current.append(candidate);
      }
    }
    if (current.length() > 0) {
      addBalanced(cues, current.toString(), fit);
    }
  }

  /**
   * Guards the renderer: a chunk that still does not fit the frame (a very wide or long word
   * sequence) is split into two halves at a word boundary instead of being shortened. A single word
   * is emitted as-is — the renderer shrinks the font for it rather than dropping letters.
   */
  private static void addBalanced(List<String> cues, String chunk, FitCheck fit) {
    String text = chunk.strip();
    if (text.isEmpty()) {
      return;
    }
    if (fit.fits(text) || words(text) <= 1) {
      cues.add(text);
      return;
    }
    List<String> parts = new ArrayList<>(List.of(text.split("\\s+")));
    int cut = Math.max(1, parts.size() / 2);
    addBalanced(cues, String.join(" ", parts.subList(0, cut)), fit);
    addBalanced(cues, String.join(" ", parts.subList(cut, parts.size())), fit);
  }

  /**
   * Folds a very short cue (an orphaned word or two after a clause break) into its neighbour when
   * the merged cue still fits the caption frame, so captions do not flash a single stray word. The
   * merged cue never exceeds the fit check: there is no character merge slack that could overflow
   * the frame.
   */
  private static void mergeShortCues(List<String> cues, FitCheck fit) {
    for (int index = cues.size() - 1; index >= 0; index--) {
      String cue = cues.get(index);
      if (words(cue) > SHORT_CUE_WORDS) {
        continue;
      }
      if (index > 0 && canMerge(cues.get(index - 1), cue, fit)) {
        cues.set(index - 1, cues.get(index - 1) + " " + cue);
        cues.remove(index);
      } else if (index == 0 && cues.size() > 1 && canMerge(cue, cues.get(1), fit)) {
        cues.set(0, cue + " " + cues.get(1));
        cues.remove(1);
      }
    }
  }

  private static boolean canMerge(String first, String second, FitCheck fit) {
    String merged = first + " " + second;
    return words(merged) <= MAX_CUE_WORDS && fits(merged, fit);
  }

  private static BigDecimal seconds(double value) {
    return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP);
  }
}
