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

  @Test
  void countsWordsAndEstimatesNarrationDurationAt150WordsPerMinute() {
    assertThat(ScriptTextAnalyzer.wordCount(BODY)).isEqualTo(BODY.strip().split("\\s+").length);
    assertThat(ScriptTextAnalyzer.wordCount("   ")).isZero();
    assertThat(ScriptTextAnalyzer.estimatedDurationSeconds(25)).isEqualTo(10);
    assertThat(ScriptTextAnalyzer.estimatedDurationSeconds(0)).isZero();
  }

  @Test
  void derivesScenesThatSpeakTheHookFirstAndTheCtaLast() {
    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, BODY, "Cinematic", AspectRatio.PORTRAIT);

    assertThat(scenes).hasSize(2);
    ScriptScene first = scenes.get(0);
    assertThat(first.index()).isEqualTo(1);
    assertThat(first.narration())
        .startsWith("Stop scrolling — this changes everything. Here is the part everyone skips.");
    assertThat(first.narration()).doesNotContain("[CTA]");
    assertThat(first.visualPrompt())
        .startsWith("Here is the part everyone skips.")
        .doesNotContain("Stop scrolling")
        .contains("cinematic")
        .contains("9:16");
    assertThat(first.durationSeconds()).isBetween(1, 30);
    assertThat(scenes.get(1).narration()).startsWith("Three signals to watch.");
    assertThat(scenes.get(1).narration())
        .endsWith("Follow for the next brief — same time tomorrow.");
    assertThat(scenes.get(1).narration()).doesNotContain("[");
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
   * text excluded.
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

    assertThat(scenes).hasSize(5);
    assertThat(scenes.get(0).narration())
        .isEqualTo(
            "Stop wearing your glasses just to take photos — you're missing the best hack."
                + " Picture sitting in a chaotic coffee shop, staring at a whiteboard full of"
                + " notes.");
    assertThat(scenes.get(1).narration())
        .startsWith("You say, \"Hey Meta, summarize the action items");
    assertThat(scenes.get(4).narration())
        .endsWith(
            "Your debrief is finished before you reach your car."
                + " Hit follow for more advanced workflows.");
    assertThat(scenes.get(0).visualPrompt()).startsWith("Picture sitting in a chaotic coffee shop");
    assertThat(scenes).allSatisfy(scene -> assertThat(scene.narration()).doesNotContain("["));
    assertThat(scenes.get(0).id()).isNotEqualTo(scenes.get(1).id());
  }

  @Test
  void captionForKeepsTheWholeNarrationAndOnlyCapsAbsurdlyLongText() {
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
    assertThat(caption).hasSizeLessThanOrEqualTo(601);
    assertThat(caption).endsWith("…");
    assertThat(caption).doesNotEndWith(" …");
  }

  @Test
  void bodyWithoutSceneMarkersBecomesASingleScene() {
    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(
            SCRIPT_ID, "A single continuous narration.", "Anime", AspectRatio.SQUARE);
    assertThat(scenes).hasSize(1);
    assertThat(scenes.get(0).narration()).isEqualTo("A single continuous narration.");
    assertThat(scenes.get(0).visualPrompt()).contains("1:1");
  }
}
