package com.yippilo.studio.application.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.ScriptScene;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScriptTextAnalyzerTest {

  private static final UUID SCRIPT_ID = new UUID(1, 1);

  private static final String BODY =
      """
      [HOOK]
      Stop scrolling — this changes everything.

      [SCENE 1]
      Here is the part everyone skips. The assumption underneath the headline is wrong.

      [SCENE 2]
      Three signals to watch. One number to remember. One decision to postpone.

      [CTA]
      Follow for the next brief — same time tomorrow.
      """;

  private static final String SHOT_BODY =
      """
      [HOOK]
      One gold touch ends everything.

      [BIBLE]
      King Midas, middle-aged bearded king in a white robe, golden palace hall, warm gold palette.

      [SHOT 1]
      SAY: Midas asks the god for one wish.
      SHOW: Wide shot of a bearded king kneeling in a marble hall, golden light pouring down.

      [SHOT 2]
      SAY: The wish is granted before he can take it back.
      SHOW: Close-up of the king's hands trembling as gold spreads across a marble table.

      [CTA]
      Follow for the rest of the curse.
      """;

  @Test
  void countsWordsAndEstimatesNarrationDurationAt150WordsPerMinute() {
    assertThat(ScriptTextAnalyzer.wordCount(BODY)).isEqualTo(BODY.strip().split("\\s+").length);
    assertThat(ScriptTextAnalyzer.wordCount("   ")).isZero();
    assertThat(ScriptTextAnalyzer.estimatedDurationSeconds(25)).isEqualTo(10);
    assertThat(ScriptTextAnalyzer.estimatedDurationSeconds(0)).isZero();
  }

  @Test
  void derivesShotsFromShotBlocksWithSayNarrationAndShowVisuals() {
    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(
            SCRIPT_ID, SHOT_BODY, "Mythology", AspectRatio.PORTRAIT, null);

    // The hook is spoken over the first shot; hook plus SAY fit in 12 words so they stay one scene,
    // and the call to action becomes its own scene instead of lengthening the last picture.
    assertThat(scenes).hasSize(3);
    assertThat(scenes).extracting(ScriptScene::index).containsExactly(1, 2, 3);
    assertThat(scenes.get(0).narration())
        .isEqualTo("One gold touch ends everything. Midas asks the god for one wish.");
    assertThat(scenes.get(1).narration())
        .isEqualTo("The wish is granted before he can take it back.");
    assertThat(scenes.get(2).narration()).isEqualTo("Follow for the rest of the curse.");
    // The visual comes from the SHOW line plus the story bible, never from the spoken words and
    // never carrying an aspect ratio token like "9:16" (models print it as literal text).
    assertThat(scenes.get(0).visualPrompt())
        .contains("Wide shot of a bearded king kneeling")
        .contains("King Midas, middle-aged bearded king")
        .contains("single full-bleed frame")
        .contains("no text")
        .doesNotContain("9:16");
    assertThat(scenes.get(1).visualPrompt()).contains("Close-up of the king's hands trembling");
    // The call to action reuses the last shot's subject for its own picture, with a distinct beat
    // framing instead of asking for the identical still twice.
    assertThat(scenes.get(2).visualPrompt())
        .contains("Close-up of the king's hands trembling")
        .isNotEqualTo(scenes.get(1).visualPrompt());
    assertThat(scenes)
        .allSatisfy(scene -> {
          assertThat(scene.narration()).doesNotContain("[");
          assertThat(scene.durationSeconds()).isBetween(1, 6);
        });
  }

  @Test
  void writesNoAspectRatioTokenIntoAnyImagePrompt() {
    for (AspectRatio ratio : AspectRatio.values()) {
      List<ScriptScene> scenes =
          ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, SHOT_BODY, "Anime", ratio, null);
      assertThat(scenes)
          .allSatisfy(scene -> assertThat(scene.visualPrompt()).doesNotContain(ratio.value()));
    }
  }

  @Test
  void splitsLegacyScenesIntoShortShotsAndSpeaksTheHookFirstAndTheCtaLast() {
    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, BODY, "Cinematic", AspectRatio.PORTRAIT);

    // Legacy [SCENE n] narration is split into shots of at most 12 words each, and the call to
    // action
    // gets its own scene instead of lengthening the last picture.
    assertThat(scenes).hasSize(4);
    assertThat(scenes.get(0).index()).isEqualTo(1);
    assertThat(scenes.get(0).narration())
        .isEqualTo("Stop scrolling — this changes everything. Here is the part everyone skips.");
    assertThat(scenes.get(0).visualPrompt())
        .startsWith("Here is the part everyone skips.")
        .doesNotContain("Stop scrolling")
        .contains("cinematic")
        .doesNotContain("9:16");
    assertThat(scenes.get(1).narration())
        .isEqualTo("The assumption underneath the headline is wrong.");
    assertThat(scenes.get(scenes.size() - 1).narration())
        .isEqualTo("Follow for the next brief — same time tomorrow.");
    assertThat(scenes).allSatisfy(scene -> assertThat(scene.narration()).doesNotContain("["));
    assertThat(scenes).allSatisfy(scene -> assertThat(scene.durationSeconds()).isBetween(1, 6));
  }

  @Test
  void sceneIdentifiersAreDeterministicForAGivenScript() {
    List<ScriptScene> first =
        ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, BODY, "Cinematic", AspectRatio.PORTRAIT);
    List<ScriptScene> second =
        ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, BODY, "Cinematic", AspectRatio.PORTRAIT);
    assertThat(first.get(0).id()).isEqualTo(second.get(0).id());
    assertThat(first.get(1).id()).isNotEqualTo(first.get(0).id());
  }

  /**
   * The script generator writes markers inline with the narration on a single line ({@code [SCENE
   * 2] You say ...}); such a body must still break down into one scene per block with the hook/CTA
   * text excluded, and legacy scenes are split into short shots.
   */
  private static final String INLINE_BODY =
      """
      [HOOK] Stop wearing your glasses just to take photos — you're missing the best hack.

      [SCENE 1] Picture sitting in a chaotic coffee shop, staring at a whiteboard full of notes.

      [SCENE 2] You say, "Hey Meta, summarize the action items into a clean bulleted list."

      [SCENE 3] Pair that voice command with an automation app like Make or Zapier.

      [SCENE 4] The glasses transcribe your spoken notes and push them into Notion.

      [SCENE 5] Your debrief is finished before you reach your car.

      [CTA] Hit follow for more advanced workflows.
      """;

  @Test
  void derivesScenesFromInlineSceneMarkersOnTheSameLineAsNarration() {
    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, INLINE_BODY, "Cinematic", AspectRatio.PORTRAIT);

    assertThat(scenes).hasSizeGreaterThanOrEqualTo(5);
    assertThat(scenes.get(0).narration())
        .isEqualTo("Stop wearing your glasses just to take photos —");
    assertThat(scenes.get(0).visualPrompt()).startsWith("Picture sitting in a chaotic coffee shop");
    // Joining the scenes back gives the whole spoken script: hook first, call to action last.
    assertThat(String.join(" ", scenes.stream().map(ScriptScene::narration).toList()))
        .startsWith("Stop wearing your glasses just to take photos — you're missing the best hack.")
        .endsWith("Hit follow for more advanced workflows.");
    assertThat(scenes).allSatisfy(scene -> assertThat(scene.narration()).doesNotContain("["));
    assertThat(scenes.get(0).id()).isNotEqualTo(scenes.get(1).id());
    // Legacy scenes are split into shots of at most 12 words, the hook is split off the first shot,
    // and nothing holds a picture for longer than the publish gate allows.
    assertThat(scenes)
        .allSatisfy(scene -> {
          assertThat(ScriptTextAnalyzer.wordCount(scene.narration())).isLessThanOrEqualTo(12);
          assertThat(scene.durationSeconds()).isBetween(1, 6);
        });
  }

  /** The script whose gate report named scenes 1 (12 s) and 8 (7 s) as held pictures. */
  private static final String LONG_HOOK_BODY =
      """
      [HOOK]
      Imagine celebrating the New Year, only for your best friend to vanish from a locked room at midnight.

      [BIBLE]
      Clara, late twenties with dark hair and a red sweater, a warm city apartment, soft tungsten palette.

      [SHOT 1]
      SAY: On December thirty-first, Clara hosted a cozy gathering in her apartment.
      SHOW: Wide shot of a warm living room filled with friends raising their glasses.

      [SHOT 2]
      SAY: Laughter filled the living room as the clock ticked down to midnight.
      SHOW: Close-up of a wall clock approaching midnight above a crowded table.

      [CTA]
      Drop a comment with your theory on how she vanished, and follow for more chilling mysteries.
      """;

  @Test
  void longHookAndCallToActionBecomeTheirOwnScenesSoNoPictureOutlivesTheGateLimit() {
    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(
            SCRIPT_ID, LONG_HOOK_BODY, "Cinematic", AspectRatio.PORTRAIT);

    // The 18-word hook and the 16-word call to action used to be folded into the first and last
    // shot (12 s and 7 s of one picture). They are now split at clause boundaries, so every scene
    // stays at or below 12 words — five seconds, under the quality gate's six-second limit.
    assertThat(scenes)
        .allSatisfy(scene -> {
          assertThat(ScriptTextAnalyzer.wordCount(scene.narration())).isLessThanOrEqualTo(12);
          assertThat(scene.durationSeconds()).isBetween(1, 6);
        });
    assertThat(scenes.get(0).narration()).startsWith("Imagine celebrating the New Year,");
    assertThat(scenes.get(scenes.size() - 1).narration())
        .endsWith("follow for more chilling mysteries.");
    // The split pieces of one shot keep that shot's subject (so the character stays the same) but
    // each picture gets its own beat framing instead of the identical image prompt twice.
    assertThat(scenes.get(0).visualPrompt()).contains("Wide shot of a warm living room");
    assertThat(scenes.get(1).visualPrompt())
        .contains("Wide shot of a warm living room")
        .isNotEqualTo(scenes.get(0).visualPrompt());
  }

  @Test
  void captionForKeepsTheWholeNarrationAndNeverAddsAnEllipsis() {
    assertThat(ScriptTextAnalyzer.captionFor("Short line.")).isEqualTo("Short line.");
    assertThat(ScriptTextAnalyzer.captionFor("   ")).isEmpty();
    assertThat(ScriptTextAnalyzer.captionFor(null)).isEmpty();
    String twoSentences =
        "You say, \"Hey Meta, summarize the list.\" The AI processes it instantly.";
    assertThat(ScriptTextAnalyzer.captionFor(twoSentences)).isEqualTo(twoSentences);
    assertThat(ScriptTextAnalyzer.captionFor("Line one\n\n  line two"))
        .isEqualTo("Line one line two");
    String veryLong = "word ".repeat(400).strip();
    String caption = ScriptTextAnalyzer.captionFor(veryLong);
    assertThat(caption).isEqualTo(veryLong);
    assertThat(caption).doesNotContain("…");
  }

  @Test
  void keepsTheNoTextRuleAndTheSubjectWhenTheBibleWouldOverflowThePrompt() {
    String longShow =
        "A small green dragon with round glasses standing in a lantern-lit library, looking up at a"
            + " tall shelf of dusty books while warm light falls across the wooden floor";
    String longBible =
        "Ember, a small green dragon with round glasses and a red scarf, and the lantern-lit library"
            + " of the old town, warm amber and deep teal palette with soft painted textures, hand"
            + " inked outlines and a storybook feel that keeps every frame consistent";
    String body =
        "[BIBLE]\n"
            + longBible
            + "\n\n[SHOT 1]\nSAY: Ember tried to breathe fire.\nSHOW: "
            + longShow
            + "\n";

    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, body, "Storybook", AspectRatio.PORTRAIT);

    assertThat(scenes).hasSize(1);
    String prompt = scenes.get(0).visualPrompt();
    // The prompt stays inside the model budget, and the constraints that stop an image model from
    // lettering the picture survive the shortening (REQ-VQ-03).
    assertThat(prompt.length()).isLessThanOrEqualTo(400);
    assertThat(prompt).contains(ScriptTextAnalyzer.NO_TEXT_RULE);
    assertThat(prompt).contains("no text").contains("single full-bleed frame");
    // The subject (what the picture must show) is kept ahead of the bible (who is in it).
    assertThat(prompt).startsWith("A small green dragon with round glasses");
    assertThat(prompt).contains("Ember").contains("green dragon");
  }

  @Test
  void splitsALongShotIntoPicturesThatShareTheSubjectButNotTheFraming() {
    String body =
        "[BIBLE]\nEmber, a small green dragon with a red scarf, lantern-lit library, amber palette.\n\n"
            + "[SHOT 1]\n"
            + "SAY: Ember tried to breathe fire, but nothing came out at all, no matter how hard he"
            + " tried and how loudly he growled at the ceiling.\n"
            + "SHOW: Close-up of a small green dragon in a lantern-lit library, looking up at a"
            + " tall wooden shelf.\n";

    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, body, "Storybook", AspectRatio.PORTRAIT);

    assertThat(scenes).hasSizeGreaterThan(1);
    // Every picture of the split shot keeps the dragon and the library (stable identity, REQ-VQ-02)
    // but asks for its own beat instead of the identical still several times (REQ-VQ-08).
    assertThat(scenes)
        .allSatisfy(scene -> {
          assertThat(scene.visualPrompt())
              .contains("small green dragon")
              .contains("lantern-lit library");
          assertThat(scene.visualPrompt()).contains(ScriptTextAnalyzer.NO_TEXT_RULE);
        });
    assertThat(scenes.get(0).visualPrompt()).doesNotContain("of the same subject");
    assertThat(scenes.get(1).visualPrompt()).contains("medium shot of the same subject");
    assertThat(scenes.get(1).visualPrompt()).isNotEqualTo(scenes.get(0).visualPrompt());
    assertThat(scenes.stream().map(ScriptScene::visualPrompt).distinct().count())
        .isEqualTo(scenes.size());
  }

  @Test
  void carriesAShotsNegativeActionIntoThePromptWithoutLosingTheNoTextRule() {
    String body =
        "[SHOT 1]\n"
            + "SAY: The dragon tried to breathe fire.\n"
            + "SHOW: Close-up of a small green dragon in a lantern-lit library, looking up at a tall shelf.\n"
            + "NOT: fire, smoke or glowing embers\n";

    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, body, "Storybook", AspectRatio.PORTRAIT);

    assertThat(scenes).hasSize(1);
    assertThat(scenes.get(0).visualPrompt())
        .contains("must not show: fire, smoke or glowing embers")
        .contains(ScriptTextAnalyzer.NO_TEXT_RULE)
        .contains("small green dragon");
    assertThat(scenes.get(0).visualPrompt().length()).isLessThanOrEqualTo(400);
  }

  @Test
  void auditsAScriptForTheDefectsThatMakeThePicturesDisagreeWithTheWords() {
    String body =
        "[SHOT 1]\n"
            + "SAY: Ember tried to breathe fire, but no fire came out at all.\n"
            + "SHOW: A dragon breathing fire in a library\n"
            + "\n[SHOT 2]\n"
            + "SAY: He sat down with a thud.\n"
            + "\n[SHOT 3]\n"
            + "SAY: A sign explains everything.\n"
            + "SHOW: A wide shot of the library with a big title card reading the rules\n"
            + "\n[SHOT 4]\n"
            + "SAY: He tried again.\n"
            + "SHOW: A wide shot of the library with a big title card reading the rules\n";

    List<ScriptTextAnalyzer.ScriptIssue> issues = ScriptTextAnalyzer.audit(body);

    assertThat(issues)
        .extracting(ScriptTextAnalyzer.ScriptIssue::code)
        .containsExactly(
            "SHOT_CONTRADICTION",
            "SHOT_MISSING_VISUAL",
            "SHOT_REQUESTS_ON_SCREEN_TEXT",
            "SHOT_REQUESTS_ON_SCREEN_TEXT",
            "SCRIPT_REPEATED_VISUAL");
    assertThat(issues.get(0).shotNumber()).isEqualTo(1);
    assertThat(issues.get(0).message()).startsWith("Shot 1:").contains("SHOT_CONTRADICTION");
    assertThat(issues.get(4).shotNumber()).isEqualTo(4);
  }

  @Test
  void auditLeavesACleanScriptAloneAndNeverMistakesTheNoTextRuleForALetteringRequest() {
    String body =
        "[BIBLE]\nEmber, a small green dragon, lantern-lit library, amber palette.\n\n"
            + "[SHOT 1]\nSAY: Ember tried to breathe fire.\n"
            + "SHOW: A small green dragon looking up at a tall shelf, no text in the frame.\n\n"
            + "[SHOT 2]\nSAY: Nothing came out, not even a spark.\n"
            + "SHOW: The dragon sitting on a wooden stool with a red scarf, quiet library behind him.\n";

    assertThat(ScriptTextAnalyzer.audit(body)).isEmpty();
  }

  @Test
  void bodyWithoutSceneMarkersBecomesASingleScene() {
    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(
            SCRIPT_ID, "A single continuous narration.", "Anime", AspectRatio.SQUARE);
    assertThat(scenes).hasSize(1);
    assertThat(scenes.get(0).narration()).isEqualTo("A single continuous narration.");
    assertThat(scenes.get(0).visualPrompt())
        .contains("anime")
        .contains("single full-bleed frame")
        .doesNotContain("1:1");
  }
}
