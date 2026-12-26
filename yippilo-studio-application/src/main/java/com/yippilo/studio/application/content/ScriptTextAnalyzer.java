package com.yippilo.studio.application.content;

import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.ScriptScene;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Deterministic script metrics and scene derivation (FR-CONT-008/009). Word count assumes ~150 wpm
 * narration (2.5 words per second) and scenes come from {@code [SCENE n]} blocks; {@code [HOOK]}
 * and {@code [CTA]} sections are excluded from scene narration.
 */
public final class ScriptTextAnalyzer {

  private static final Pattern SCENE_HEADER =
      Pattern.compile("^\\[SCENE\\s+\\d+]$", Pattern.CASE_INSENSITIVE);
  private static final Pattern OTHER_HEADER = Pattern.compile("^\\[[A-Z][A-Z0-9 _-]*]$");
  private static final double WORDS_PER_SECOND = 2.5;
  private static final int MAX_SCENE_SECONDS = 12;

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
    List<String> blocks = sceneBlocks(body);
    if (blocks.isEmpty()) {
      String trimmed = body == null ? "" : body.strip();
      if (!trimmed.isEmpty()) {
        blocks = List.of(trimmed);
      }
    }
    String style = visualStyle == null || visualStyle.isBlank() ? "Cinematic" : visualStyle.strip();
    AspectRatio ratio = aspectRatio == null ? AspectRatio.PORTRAIT : aspectRatio;
    List<ScriptScene> scenes = new ArrayList<>();
    for (int index = 0; index < blocks.size(); index++) {
      String narration = blocks.get(index);
      int words = wordCount(narration);
      int duration = Math.max(1, Math.min(MAX_SCENE_SECONDS, estimatedDurationSeconds(words)));
      scenes.add(
          new ScriptScene(
              UUID.nameUUIDFromBytes(
                  (scriptId + ":scene:" + (index + 1)).getBytes(StandardCharsets.UTF_8)),
              index + 1,
              narration,
              visualPrompt(narration, style, ratio),
              duration));
    }
    return scenes;
  }

  private static List<String> sceneBlocks(String body) {
    List<String> blocks = new ArrayList<>();
    if (body == null || body.isBlank()) {
      return blocks;
    }
    StringBuilder current = null;
    for (String rawLine : body.split("\\R")) {
      String line = rawLine.strip();
      if (SCENE_HEADER.matcher(line).matches()) {
        addBlock(blocks, current);
        current = new StringBuilder();
      } else if (OTHER_HEADER.matcher(line).matches()) {
        // [HOOK] / [CTA] and similar markers close the current scene and are not narration.
        addBlock(blocks, current);
        current = null;
      } else if (current != null) {
        current.append(rawLine).append('\n');
      }
    }
    addBlock(blocks, current);
    return blocks;
  }

  private static void addBlock(List<String> blocks, StringBuilder current) {
    if (current == null) {
      return;
    }
    String text = current.toString().strip();
    if (!text.isEmpty()) {
      blocks.add(text);
    }
  }

  private static String visualPrompt(String narration, String style, AspectRatio aspectRatio) {
    String sentence = firstSentence(narration);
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
