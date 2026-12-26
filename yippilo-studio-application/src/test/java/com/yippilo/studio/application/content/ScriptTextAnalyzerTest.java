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
  void derivesScenesFromSceneBlocksExcludingHookAndCta() {
    List<ScriptScene> scenes =
        ScriptTextAnalyzer.deriveScenes(SCRIPT_ID, BODY, "Cinematic", AspectRatio.PORTRAIT);

    assertThat(scenes).hasSize(2);
    ScriptScene first = scenes.get(0);
    assertThat(first.index()).isEqualTo(1);
    assertThat(first.narration()).startsWith("Here is the part everyone skips.");
    assertThat(first.narration()).doesNotContain("[CTA]");
    assertThat(first.visualPrompt()).contains("cinematic").contains("9:16");
    assertThat(first.durationSeconds()).isBetween(1, 12);
    assertThat(scenes.get(1).narration()).startsWith("Three signals to watch.");
    assertThat(scenes.get(1).narration()).doesNotContain("Follow for the next brief");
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
