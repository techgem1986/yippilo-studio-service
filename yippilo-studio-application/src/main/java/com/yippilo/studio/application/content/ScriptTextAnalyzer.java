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
 * Deterministic script metrics and scene derivation (FR-CONT-008/009). Word count assumes ~150 wpm
 * narration (2.5 words per second) and scenes come from {@code [SCENE n]} blocks.
 *
 * <p>The {@code [HOOK]} and {@code [CTA]} sections are never dropped: the hook is folded into the
 * first scene's spoken narration and the call to action into the last scene's, so the voiceover,
 * the burned-in captions and therefore the rendered video always open with the hook and close with
 * the CTA. Scene visuals keep deriving from the scene's own narration only.
 */
public final class ScriptTextAnalyzer {

  private static final Pattern SCENE_HEADER =
      Pattern.compile("^\\[SCENE\\s+(\\d+)]\\s*:?\\s*(.*)$", Pattern.CASE_INSENSITIVE);
  private static final Pattern SECTION_HEADER =
      Pattern.compile("^\\[([A-Z][A-Z0-9 _-]*)]\\s*:?\\s*(.*)$", Pattern.CASE_INSENSITIVE);
  private static final double WORDS_PER_SECOND = 2.5;
  private static final int MAX_SCENE_SECONDS = 30;
  private static final int MAX_CAPTION_CHARS = 600;

  private enum BlockKind {
    HOOK,
    SCENE,
    CTA,
    OTHER
  }

  private record Block(BlockKind kind, String text) {}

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
    String hook = null;
    String cta = null;
    List<String> blocks = new ArrayList<>();
    for (Block block : parseBlocks(body)) {
      switch (block.kind()) {
        case HOOK -> hook = hook == null ? block.text() : hook;
        case CTA -> cta = cta == null ? block.text() : cta;
        case SCENE -> blocks.add(block.text());
        default -> {
          // Unknown bracketed sections are not narration.
        }
      }
    }
    if (blocks.isEmpty()) {
      String trimmed = body == null ? "" : body.strip();
      if (!trimmed.isEmpty()) {
        blocks.add(trimmed);
        hook = null;
        cta = null;
      }
    }
    String style = visualStyle == null || visualStyle.isBlank() ? "Cinematic" : visualStyle.strip();
    AspectRatio ratio = aspectRatio == null ? AspectRatio.PORTRAIT : aspectRatio;
    List<ScriptScene> scenes = new ArrayList<>();
    for (int index = 0; index < blocks.size(); index++) {
      String sceneText = blocks.get(index);
      String narration = spokenNarration(sceneText, index, blocks.size(), hook, cta);
      int duration =
          Math.max(1, Math.min(MAX_SCENE_SECONDS, estimatedDurationSeconds(wordCount(narration))));
      scenes.add(
          new ScriptScene(
              UUID.nameUUIDFromBytes(
                  (scriptId + ":scene:" + (index + 1)).getBytes(StandardCharsets.UTF_8)),
              index + 1,
              narration,
              visualPrompt(sceneText, style, ratio),
              duration));
    }
    return scenes;
  }

  /**
   * Spoken narration for a scene: its own text, prefixed with the script's {@code [HOOK]} on the
   * first scene and suffixed with the {@code [CTA]} on the last one so neither section is lost from
   * the voiceover or the captions.
   */
  private static String spokenNarration(
      String sceneText, int index, int sceneCount, String hook, String cta) {
    String narration = sceneText;
    if (index == 0 && hook != null && !hook.isBlank()) {
      narration = hook + " " + narration;
    }
    if (index == sceneCount - 1 && cta != null && !cta.isBlank()) {
      narration = narration + " " + cta;
    }
    return narration;
  }

  /**
   * Scene blocks are delimited by {@code [SCENE n]} headers, which may be written either on their
   * own line or inline before the narration ({@code [SCENE 2] You say ...} — the shape the script
   * generator produces). {@code [HOOK]} and {@code [CTA]} sections are captured as their own block
   * kinds and any other bracketed heading is ignored.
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
      Matcher scene = SCENE_HEADER.matcher(line);
      Matcher section = SECTION_HEADER.matcher(line);
      if (scene.matches()) {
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
   * Caption source for a scene (FR-VID-007): the scene's full narration, whitespace-normalised. The
   * renderer splits it into timed caption cues, so no sentence is dropped here; only an
   * unreasonably long narration is capped with an ellipsis on a word boundary. Blank narration
   * yields an empty caption.
   */
  public static String captionFor(String narration) {
    if (narration == null || narration.isBlank()) {
      return "";
    }
    String normalized = narration.strip().replaceAll("\\s+", " ");
    if (normalized.length() <= MAX_CAPTION_CHARS) {
      return normalized;
    }
    int cut = normalized.lastIndexOf(' ', MAX_CAPTION_CHARS - 1);
    if (cut <= 0) {
      cut = MAX_CAPTION_CHARS - 1;
    }
    return normalized.substring(0, cut).strip() + "…";
  }

  private static String visualPrompt(String sceneText, String style, AspectRatio aspectRatio) {
    String sentence = firstSentence(sceneText);
    String base = sentence.isEmpty() ? "Scene visual" : sentence;
    if (base.length() > 160) {
      base = base.substring(0, 160).strip();
    }
    return base
        + " — "
        + style.toLowerCase(Locale.ROOT)
        + " still, cinematic lighting, "
        + aspectRatio.value();
  }

  private static String firstSentence(String text) {
    String trimmed = text.strip();
    for (int index = 0; index < trimmed.length(); index++) {
      char ch = trimmed.charAt(index);
      if (ch == '.' || ch == '!' || ch == '?') {
        return trimmed.substring(0, index + 1).strip();
      }
    }
    return trimmed.length() <= 120 ? trimmed : trimmed.substring(0, 120).strip();
  }
}
