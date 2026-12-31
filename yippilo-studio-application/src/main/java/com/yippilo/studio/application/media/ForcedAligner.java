package com.yippilo.studio.application.media;

import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.WordTiming;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Aligns the words of the script to the word timestamps a speech-to-text provider measured in the
 * generated narration (FR-VID-007).
 *
 * <p>The script keeps its own spelling for display — a transcription model regularly misspells
 * names and brand words — while only the times are borrowed from the transcript. Words are matched
 * with a longest-common-subsequence alignment over normalised tokens; the words a transcript missed
 * (whole names, numbers) are interpolated between the neighbouring matched anchors proportionally
 * to their length, so every script word gets a plausible start and end.
 */
public final class ForcedAligner {

  /**
   * Aligned words for the whole narration, how much of the script the transcript matched and the
   * script words no transcript token anchored (they were interpolated between their neighbours).
   */
  public record Alignment(
      List<WordTiming> words, double matchRate, List<String> unmatched, int longestUnmatchedRun) {

    public Alignment {
      words = words == null ? List.of() : List.copyOf(words);
      unmatched = unmatched == null ? List.of() : List.copyOf(unmatched);
    }

    public Alignment(List<WordTiming> words, double matchRate) {
      this(words, matchRate, List.of(), 0);
    }

    public Alignment(List<WordTiming> words, double matchRate, List<String> unmatched) {
      this(words, matchRate, unmatched, 0);
    }

    public boolean reliable() {
      return !words.isEmpty()
          && (matchRate >= MIN_MATCH_RATE
              || (matchRate >= RELAXED_MATCH_RATE && longestUnmatchedRun <= MAX_UNMATCHED_RUN));
    }
  }

  /** Below this share of matched script words the transcript is treated as unusable. */
  public static final double MIN_MATCH_RATE = 0.9;

  /**
   * A transcript may fall a little short of {@link #MIN_MATCH_RATE} and still be usable: the words
   * without an anchor are interpolated between their matched neighbours, which stays accurate while
   * no long stretch of the script is missing. Transcription of the same audio varies from run to
   * run (a number written as digits, a compound split in two), so a slightly lower share is
   * accepted when the unmatched words are scattered.
   */
  public static final double RELAXED_MATCH_RATE = 0.8;

  /** Longest run of consecutive script words interpolation may bridge under the relaxed rule. */
  public static final int MAX_UNMATCHED_RUN = 3;

  private ForcedAligner() {}

  /** Word tokens of a text, in reading order. Punctuation-only tokens are not words. */
  public static List<String> words(String text) {
    List<String> words = new ArrayList<>();
    if (text == null || text.isBlank()) {
      return words;
    }
    for (String token : text.strip().split("\\s+")) {
      if (!normalize(token).isEmpty()) {
        words.add(token);
      }
    }
    return words;
  }

  /** Aligns the script words to the transcript word timings, keeping the script's own words. */
  public static Alignment align(String scriptText, List<WordTiming> transcript) {
    List<String> scriptWords = words(scriptText);
    if (scriptWords.isEmpty() || transcript == null || transcript.isEmpty()) {
      return new Alignment(List.of(), 0.0, scriptWords, scriptWords.size());
    }
    List<WordTiming> timed = mergeCompoundWords(scriptWords, transcript);
    int[] matchOfScriptWord = new int[scriptWords.size()];
    Arrays.fill(matchOfScriptWord, -1);
    int matches = lcsMatches(scriptWords, timed, matchOfScriptWord);
    if (matches == 0) {
      return new Alignment(List.of(), 0.0, scriptWords, scriptWords.size());
    }
    List<String> unmatched = new ArrayList<>();
    int longestRun = 0;
    int run = 0;
    for (int index = 0; index < scriptWords.size(); index++) {
      if (matchOfScriptWord[index] < 0) {
        unmatched.add(scriptWords.get(index));
        run++;
        longestRun = Math.max(longestRun, run);
      } else {
        run = 0;
      }
    }
    List<WordTiming> aligned = interpolate(scriptWords, timed, matchOfScriptWord);
    return new Alignment(aligned, (double) matches / scriptWords.size(), unmatched, longestRun);
  }

  /**
   * Whisper regularly splits a compound the script writes as one word ("oilskins" → "oil skins"),
   * which would leave the script word without an anchor. Two adjacent transcript tokens whose
   * concatenation is a script word are merged back into one token spanning both.
   */
  private static List<WordTiming> mergeCompoundWords(
      List<String> scriptWords, List<WordTiming> transcript) {
    if (transcript.size() < 2) {
      return transcript;
    }
    Set<String> scriptKeys = new HashSet<>();
    for (String word : scriptWords) {
      scriptKeys.add(normalize(word));
    }
    List<WordTiming> merged = new ArrayList<>(transcript.size());
    int index = 0;
    while (index < transcript.size()) {
      WordTiming current = transcript.get(index);
      if (index + 1 < transcript.size()) {
        WordTiming next = transcript.get(index + 1);
        String combined = normalize(current.word()) + normalize(next.word());
        if (!combined.isEmpty() && scriptKeys.contains(combined)) {
          merged.add(
              new WordTiming(current.word() + " " + next.word(), current.startMs(), next.endMs()));
          index += 2;
          continue;
        }
      }
      merged.add(current);
      index++;
    }
    return merged;
  }

  /**
   * Longest-common-subsequence alignment on normalised tokens: returns the number of matches and
   * fills {@code matchOfScriptWord} with the matched transcript index (or -1).
   */
  private static int lcsMatches(
      List<String> scriptWords, List<WordTiming> transcript, int[] matchOfScriptWord) {
    int scriptCount = scriptWords.size();
    int transcriptCount = transcript.size();
    String[] scriptKeys = new String[scriptCount];
    String[] transcriptKeys = new String[transcriptCount];
    for (int index = 0; index < scriptCount; index++) {
      scriptKeys[index] = normalize(scriptWords.get(index));
    }
    for (int index = 0; index < transcriptCount; index++) {
      transcriptKeys[index] = normalize(transcript.get(index).word());
    }
    int[][] lcs = new int[scriptCount + 1][transcriptCount + 1];
    for (int i = scriptCount - 1; i >= 0; i--) {
      for (int j = transcriptCount - 1; j >= 0; j--) {
        lcs[i][j] =
            similar(scriptKeys[i], transcriptKeys[j])
                ? lcs[i + 1][j + 1] + 1
                : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
      }
    }
    int matches = 0;
    int i = 0;
    int j = 0;
    while (i < scriptCount && j < transcriptCount) {
      if (similar(scriptKeys[i], transcriptKeys[j])) {
        matchOfScriptWord[i] = j;
        matches++;
        i++;
        j++;
      } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
        i++;
      } else {
        j++;
      }
    }
    return matches;
  }

  /**
   * Token similarity: identical, or close enough that a transcript's spelling of a name ("My-das"
   * for "Midas") still anchors the word instead of forcing an interpolation.
   */
  private static boolean similar(String scriptKey, String transcriptKey) {
    if (scriptKey.isEmpty() || transcriptKey.isEmpty()) {
      return false;
    }
    if (scriptKey.equals(transcriptKey)) {
      return true;
    }
    if (scriptKey.length() < 4 || transcriptKey.length() < 4) {
      return false;
    }
    int longest = Math.max(scriptKey.length(), transcriptKey.length());
    return editDistance(scriptKey, transcriptKey) * 5 <= longest;
  }

  private static int editDistance(String left, String right) {
    int[] previous = new int[right.length() + 1];
    int[] current = new int[right.length() + 1];
    for (int j = 0; j <= right.length(); j++) {
      previous[j] = j;
    }
    for (int i = 1; i <= left.length(); i++) {
      current[0] = i;
      for (int j = 1; j <= right.length(); j++) {
        int cost = left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1;
        current[j] =
            Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
      }
      int[] swap = previous;
      previous = current;
      current = swap;
    }
    return previous[right.length()];
  }

  /** Gives every script word a window: matched words keep their time, the rest is interpolated. */
  private static List<WordTiming> interpolate(
      List<String> scriptWords, List<WordTiming> transcript, int[] matchOfScriptWord) {
    List<WordTiming> aligned = new ArrayList<>(scriptWords.size());
    int fallbackWordMs = averageWordMs(transcript);
    int cursor = 0;
    int index = 0;
    while (index < scriptWords.size()) {
      if (matchOfScriptWord[index] >= 0) {
        WordTiming timing = transcript.get(matchOfScriptWord[index]);
        int start = Math.max(cursor, Math.max(0, timing.startMs()));
        int end = Math.max(start + 1, timing.endMs());
        aligned.add(new WordTiming(scriptWords.get(index), start, end));
        cursor = end;
        index++;
        continue;
      }
      // A run of unmatched words up to the next matched anchor.
      int runStart = index;
      while (index < scriptWords.size() && matchOfScriptWord[index] < 0) {
        index++;
      }
      int nextAnchorMs =
          index < scriptWords.size()
              ? Math.max(cursor, transcript.get(matchOfScriptWord[index]).startMs())
              : cursor + (index - runStart) * fallbackWordMs;
      fillRun(aligned, scriptWords, runStart, index, cursor, Math.max(cursor + 1, nextAnchorMs));
      cursor = Math.max(cursor, nextAnchorMs);
    }
    return aligned;
  }

  /** Spreads the run across [fromMs, toMs) proportionally to word length. */
  private static void fillRun(
      List<WordTiming> aligned,
      List<String> scriptWords,
      int fromIndex,
      int toIndex,
      int fromMs,
      int toMs) {
    int runLength = toIndex - fromIndex;
    if (runLength <= 0) {
      return;
    }
    int totalChars = 0;
    for (int index = fromIndex; index < toIndex; index++) {
      totalChars += Math.max(1, scriptWords.get(index).length());
    }
    int span = Math.max(runLength, Math.max(1, toMs - fromMs));
    int cursor = fromMs;
    for (int index = fromIndex; index < toIndex; index++) {
      int share =
          Math.max(
              1,
              (int)
                  Math.round(
                      (double) span * Math.max(1, scriptWords.get(index).length()) / totalChars));
      int end = index == toIndex - 1 ? fromMs + span : Math.min(fromMs + span, cursor + share);
      if (end <= cursor) {
        end = cursor + 1;
      }
      aligned.add(new WordTiming(scriptWords.get(index), cursor, end));
      cursor = end;
    }
  }

  private static int averageWordMs(List<WordTiming> transcript) {
    long total = 0;
    int count = 0;
    for (WordTiming timing : transcript) {
      total += Math.max(0, timing.endMs() - timing.startMs());
      count++;
    }
    return count == 0 ? 250 : (int) Math.max(60, total / count);
  }

  /** Lower-case, punctuation-free comparison key used by the sequence alignment. */
  static String normalize(String word) {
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
    return key.toString().toLowerCase(Locale.ROOT);
  }
}
