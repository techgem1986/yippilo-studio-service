package com.yippilo.studio.application.content;

import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.ScriptScene;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic script metrics and shot derivation (FR-CONT-008/009). Word count assumes ~150 wpm
 * narration (2.5 words per second).
 *
 * <p>Scripts are written as {@code [SHOT n]} blocks with a {@code SAY:} line (the spoken words) and
 * a {@code SHOW:} line (what the picture must show), preceded by an optional {@code [BIBLE]} block
 * describing the recurring characters, setting and palette. Older {@code [SCENE n]} scripts are
 * still supported: each scene is split into shots at sentence and clause boundaries so a picture is
 * never held for much longer than five seconds.
 *
 * <p>The {@code [HOOK]} and {@code [CTA]} sections are never dropped: the hook is folded into the
 * first shot's spoken narration and the call to action into the last shot's, so the voiceover, the
 * burned-in captions and therefore the rendered video always open with the hook and close with the
 * CTA. Shot visuals keep deriving from the shot's own {@code SHOW:} description (or, for legacy
 * scripts, from its narration).
 */
public final class ScriptTextAnalyzer {

  private static final Pattern SCENE_HEADER =
      Pattern.compile("^\\[SCENE\\s+(\\d+)]\\s*:?\\s*(.*)$", Pattern.CASE_INSENSITIVE);
  private static final Pattern SHOT_HEADER =
      Pattern.compile("^\\[SHOT\\s*(\\d+)?]\\s*:?\\s*(.*)$", Pattern.CASE_INSENSITIVE);
  private static final Pattern SECTION_HEADER =
      Pattern.compile("^\\[([A-Z][A-Z0-9 _-]*)]\\s*:?\\s*(.*)$", Pattern.CASE_INSENSITIVE);
  private static final Pattern SAY_LINE =
      Pattern.compile("^SAY\\s*:\\s*(.*)$", Pattern.CASE_INSENSITIVE);
  private static final Pattern SHOW_LINE =
      Pattern.compile("^SHOW\\s*:\\s*(.*)$", Pattern.CASE_INSENSITIVE);

  private static final double WORDS_PER_SECOND = 2.5;
  private static final int MAX_SCENE_SECONDS = 30;

  /** A shot is held for 2.5–5 seconds: at most this many words of narration. */
  static final int MAX_SHOT_WORDS = 12;

  private static final int MAX_VISUAL_PROMPT_CHARS = 400;

  /**
   * Prompt suffix every image prompt carries: a single full-bleed frame, with no lettering of any
   * kind and no borders. Models that accept a negative prompt get the same rules there as well.
   */
  public static final String NO_TEXT_RULE =
      "single full-bleed frame, no text, no letters, no signs, no watermark, no borders, subject"
          + " centred in the upper two thirds and clear of the bottom caption area";

  private enum BlockKind {
    HOOK,
    SHOT,
    SCENE,
    CTA,
    BIBLE,
    OTHER
  }

  private record Block(BlockKind kind, String text) {}

  /** One parsed shot: what is said over it and what the picture shows. */
  public record Shot(String narration, String show) {}

  private ScriptTextAnalyzer() {}

  public static int wordCount(String body) {
    if (body == null) {
      return 0;
    }
    String trimmed = body.strip();
    if (trimmed.isEmpty()) {
      return 0;
    }
    return trimmed.split("\\s+").length;
  }

  public static int estimatedDurationSeconds(int wordCount) {
    if (wordCount <= 0) {
      return 0;
    }
    return Math.max(1, (int) Math.round(wordCount / WORDS_PER_SECOND));
  }

  public static List<ScriptScene> deriveScenes(
      UUID scriptId, String body, String visualStyle, AspectRatio aspectRatio) {
    return deriveScenes(scriptId, body, visualStyle, aspectRatio, null);
  }

  /**
   * Derives one {@link ScriptScene} per shot. {@code aspectRatio} is accepted for signature
   * compatibility and deliberately not written into the image prompt: models derive the frame from
   * the requested image size, and printing "9:16" in a prompt leaks literal text into the picture.
   */
  public static List<ScriptScene> deriveScenes(
      UUID scriptId, String body, String visualStyle, AspectRatio aspectRatio, String storyBible) {
    String hook = null;
    String cta = null;
    String bible = storyBible == null ? null : storyBible.strip();
    List<Shot> shots = new ArrayList<>();
    List<String> legacyScenes = new ArrayList<>();
    for (Block block : parseBlocks(body)) {
      switch (block.kind()) {
        case HOOK -> hook = hook == null ? block.text() : hook;
        case CTA -> cta = cta == null ? block.text() : cta;
        case BIBLE -> bible = bible == null || bible.isBlank() ? block.text() : bible;
        case SHOT -> {
          Shot shot = shotFrom(block.text());
          if (!shot.narration().isBlank()) {
            shots.add(shot);
          }
        }
        case SCENE -> legacyScenes.add(block.text());
        default -> {
          // Unknown bracketed sections are not narration.
        }
      }
    }
    if (shots.isEmpty()) {
      for (String scene : legacyScenes) {
        shots.addAll(splitLegacyScene(scene));
      }
    }
    if (shots.isEmpty()) {
      String trimmed = body == null ? "" : body.strip();
      if (!trimmed.isEmpty()) {
        shots.add(new Shot(trimmed, firstSentence(trimmed)));
        hook = null;
        cta = null;
        bible = null;
      }
    }
    String style = visualStyle == null || visualStyle.isBlank() ? "Cinematic" : visualStyle.strip();
    List<ScriptScene> scenes = new ArrayList<>();
    for (int index = 0; index < shots.size(); index++) {
      Shot shot = shots.get(index);
      String narration = spokenNarration(shot.narration(), index, shots.size(), hook, cta);
      String prompt = visualPrompt(shot, style, bible);
      // One picture is never held longer than ~5 seconds: a shot whose spoken line is too long (the
      // hook folded into the first shot, the call to action folded into the last one, or a long SAY
      // line) becomes several scenes, each with its own picture and its own slice of the narration.
      for (String chunk : chunkNarration(narration)) {
        int sceneNumber = scenes.size() + 1;
        int duration =
            Math.max(1, Math.min(MAX_SCENE_SECONDS, estimatedDurationSeconds(wordCount(chunk))));
        scenes.add(
            new ScriptScene(
                UUID.nameUUIDFromBytes(
                    (scriptId + ":scene:" + sceneNumber).getBytes(StandardCharsets.UTF_8)),
                sceneNumber,
                chunk,
                prompt,
                duration));
      }
    }
    return scenes;
  }

  /**
   * Spoken narration for a shot: its own text, prefixed with the script's {@code [HOOK]} on the
   * first shot and suffixed with the {@code [CTA]} on the last one so neither section is lost from
   * the voiceover or the captions.
   */
  private static String spokenNarration(
      String shotText, int index, int shotCount, String hook, String cta) {
    String narration = shotText;
    if (index == 0 && hook != null && !hook.isBlank()) {
      narration = hook + " " + narration;
    }
    if (index == shotCount - 1
        && cta != null
        && !cta.isBlank()
        // The ending shot often already carries the call to action in its own SAY line; appending
        // the [CTA] block again would repeat it.
        && !narration
            .toLowerCase(java.util.Locale.ROOT)
            .contains(cta.strip().toLowerCase(java.util.Locale.ROOT))) {
      narration = narration + " " + cta;
    }
    return narration;
  }

  /**
   * Splits a {@code [SHOT n]} block into its {@code SAY:} and {@code SHOW:} lines. A block written
   * as plain narration (no markers) is used verbatim as the spoken line, with its first sentence as
   * the picture description.
   */
  private static Shot shotFrom(String blockText) {
    StringBuilder say = new StringBuilder();
    StringBuilder show = new StringBuilder();
    StringBuilder current = say;
    boolean sawMarker = false;
    for (String rawLine : blockText.split("\\R")) {
      String line = rawLine.strip();
      if (line.isEmpty()) {
        continue;
      }
      Matcher sayMatch = SAY_LINE.matcher(line);
      Matcher showMatch = SHOW_LINE.matcher(line);
      if (sayMatch.matches()) {
        sawMarker = true;
        current = say;
        appendLine(say, sayMatch.group(1));
      } else if (showMatch.matches()) {
        sawMarker = true;
        current = show;
        appendLine(show, showMatch.group(1));
      } else {
        appendLine(current, line);
      }
    }
    String narration = say.toString().strip();
    String description = show.toString().strip();
    if (!sawMarker) {
      narration = blockText.strip();
      description = firstSentence(narration);
    }
    if (description.isEmpty()) {
      description = firstSentence(narration);
    }
    return new Shot(narration, description);
  }

  private static void appendLine(StringBuilder target, String text) {
    if (text == null || text.isBlank()) {
      return;
    }
    if (target.length() > 0) {
      target.append(' ');
    }
    target.append(text.strip());
  }

  /**
   * Splits a legacy {@code [SCENE n]} narration into shots of at most {@link #MAX_SHOT_WORDS}
   * words, breaking on sentence boundaries first and clause boundaries second, so an old script
   * still gets roughly one picture every 2.5–5 seconds.
   */
  static List<Shot> splitLegacyScene(String sceneText) {
    List<Shot> shots = new ArrayList<>();
    for (String chunk : chunkNarration(sceneText)) {
      shots.add(new Shot(chunk, firstSentence(chunk)));
    }
    return shots;
  }

  /**
   * Splits narration into pieces of at most {@link #MAX_SHOT_WORDS} words — about five seconds of
   * speech — breaking on sentence boundaries first, clause boundaries second and between words
   * last. Used for legacy scenes and for shots whose spoken line is too long, so no picture is ever
   * held past the publish quality gate's maximum picture duration.
   */
  static List<String> chunkNarration(String narrationText) {
    String normalized = narrationText == null ? "" : narrationText.strip().replaceAll("\\s+", " ");
    if (normalized.isEmpty()) {
      return List.of();
    }
    List<String> chunks = new ArrayList<>();
    for (String sentence : sentences(normalized)) {
      if (wordCount(sentence) <= MAX_SHOT_WORDS) {
        chunks.add(sentence);
      } else {
        for (String clause : clauses(sentence)) {
          if (wordCount(clause) <= MAX_SHOT_WORDS) {
            chunks.add(clause);
          } else {
            chunks.addAll(splitByWords(clause));
          }
        }
      }
    }
    List<String> grouped = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (String chunk : chunks) {
      if (current.length() > 0 && wordCount(current + " " + chunk) > MAX_SHOT_WORDS) {
        grouped.add(current.toString());
        current = new StringBuilder();
      }
      appendLine(current, chunk);
    }
    if (current.length() > 0) {
      grouped.add(current.toString());
    }
    return grouped;
  }

  private static List<String> sentences(String text) {
    List<String> sentences = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (int index = 0; index < text.length(); index++) {
      char ch = text.charAt(index);
      current.append(ch);
      if (ch == '.' || ch == '!' || ch == '?') {
        char next = index + 1 < text.length() ? text.charAt(index + 1) : ' ';
        if (Character.isWhitespace(next)) {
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

  private static List<String> clauses(String sentence) {
    List<String> clauses = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (int index = 0; index < sentence.length(); index++) {
      char ch = sentence.charAt(index);
      current.append(ch);
      boolean dashBreak = (ch == '—' || ch == '–') && current.length() > 1;
      boolean punctBreak =
          ",;:".indexOf(ch) >= 0
              && index + 1 < sentence.length()
              && Character.isWhitespace(sentence.charAt(index + 1));
      if (dashBreak || punctBreak) {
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

  /**
   * Splits a clause that is longer than {@link #MAX_SHOT_WORDS} into balanced pieces (13 words
   * become 7 + 6, not 12 + 1), so a cut that has to fall inside a phrase still leaves two readable
   * captions.
   */
  private static List<String> splitByWords(String text) {
    String trimmed = text.trim();
    String[] words = trimmed.split("\\s+");
    if (words.length <= MAX_SHOT_WORDS) {
      return List.of(trimmed);
    }
    int chunkCount = (int) Math.ceil(words.length / (double) MAX_SHOT_WORDS);
    int chunkSize = (int) Math.ceil(words.length / (double) chunkCount);
    List<String> chunks = new ArrayList<>(chunkCount);
    for (int start = 0; start < words.length; start += chunkSize) {
      int end = Math.min(words.length, start + chunkSize);
      chunks.add(String.join(" ", java.util.Arrays.copyOfRange(words, start, end)));
    }
    return chunks;
  }

  /**
   * Block headers are {@code [SHOT n]} (or bare {@code [SHOT]}), {@code [SCENE n]} for legacy
   * scripts, {@code [HOOK]}, {@code [CTA]} and {@code [BIBLE]}; any other bracketed heading is
   * ignored. Headers may sit on their own line or inline before the text.
   */
  private static List<Block> parseBlocks(String body) {
    List<Block> blocks = new ArrayList<>();
    if (body == null || body.isBlank()) {
      return blocks;
    }
    BlockKind kind = null;
    StringBuilder current = null;
    for (String rawLine : body.split("\\R")) {
      String line = rawLine.strip();
      Matcher shot = SHOT_HEADER.matcher(line);
      Matcher scene = SCENE_HEADER.matcher(line);
      Matcher section = SECTION_HEADER.matcher(line);
      if (shot.matches()) {
        addBlock(blocks, kind, current);
        kind = BlockKind.SHOT;
        current = new StringBuilder();
        appendInline(current, shot.group(2));
      } else if (scene.matches()) {
        addBlock(blocks, kind, current);
        kind = BlockKind.SCENE;
        current = new StringBuilder();
        appendInline(current, scene.group(2));
      } else if (section.matches()) {
        addBlock(blocks, kind, current);
        String name = section.group(1) == null ? "" : section.group(1).strip();
        kind =
            switch (name.toUpperCase(Locale.ROOT)) {
              case "HOOK" -> BlockKind.HOOK;
              case "CTA" -> BlockKind.CTA;
              case "BIBLE", "STORY BIBLE" -> BlockKind.BIBLE;
              default -> BlockKind.OTHER;
            };
        current = new StringBuilder();
        appendInline(current, section.group(2));
      } else if (current != null) {
        current.append(rawLine).append('\n');
      }
    }
    addBlock(blocks, kind, current);
    return blocks;
  }

  private static void appendInline(StringBuilder target, String inline) {
    if (inline != null && !inline.strip().isEmpty()) {
      target.append(inline.strip()).append('\n');
    }
  }

  private static void addBlock(List<Block> blocks, BlockKind kind, StringBuilder current) {
    if (kind == null || current == null) {
      return;
    }
    String text = current.toString().strip();
    if (!text.isEmpty()) {
      blocks.add(new Block(kind, text));
    }
  }

  /**
   * Caption source for a shot (FR-VID-007): the shot's full narration, whitespace-normalised. The
   * renderer splits it into timed caption cues and never ellipsizes — a cue too long for the frame
   * is split into two cues — so nothing is capped or shortened here. Blank narration yields an
   * empty caption.
   */
  public static String captionFor(String narration) {
    if (narration == null || narration.isBlank()) {
      return "";
    }
    return narration.strip().replaceAll("\\s+", " ");
  }

  /**
   * Builds the image prompt from what the shot must SHOW (subject, action, camera), the series art
   * style and the script's story bible. The prompt carries the no-text/full-bleed rule and never
   * prints an aspect ratio: an aspect ratio token leaks literal text into generated pictures.
   */
  private static String visualPrompt(Shot shot, String style, String storyBible) {
    String subject = shot.show() == null || shot.show().isBlank() ? "Scene visual" : shot.show();
    StringBuilder prompt = new StringBuilder(subject.strip());
    prompt.append(" — ").append(style.toLowerCase(Locale.ROOT)).append(" still");
    if (storyBible != null && !storyBible.isBlank()) {
      String bible = storyBible.strip().replaceAll("\\s+", " ");
      prompt.append(", ").append(bible);
    }
    prompt.append(", ").append(NO_TEXT_RULE);
    if (prompt.length() > MAX_VISUAL_PROMPT_CHARS) {
      return prompt.substring(0, MAX_VISUAL_PROMPT_CHARS).strip();
    }
    return prompt.toString();
  }

  private static String firstSentence(String text) {
    String trimmed = text == null ? "" : text.strip();
    for (int index = 0; index < trimmed.length(); index++) {
      char ch = trimmed.charAt(index);
      if (ch == '.' || ch == '!' || ch == '?') {
        return trimmed.substring(0, index + 1).strip();
      }
    }
    return trimmed.length() <= 120 ? trimmed : trimmed.substring(0, 120).strip();
  }
}
