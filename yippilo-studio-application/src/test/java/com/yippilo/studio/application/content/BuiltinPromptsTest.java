package com.yippilo.studio.application.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BuiltinPromptsTest {

  @Test
  void builtinsCoverEveryPromptKindWithUniqueKeysAndFormatMarkers() {
    List<BuiltinPrompts.Builtin> builtins = BuiltinPrompts.all();
    Set<String> keys = new HashSet<>();
    Set<String> kinds = new HashSet<>();
    for (BuiltinPrompts.Builtin builtin : builtins) {
      keys.add(builtin.templateKey());
      kinds.add(builtin.kind().name());
      assertThat(builtin.content()).isNotBlank();
      assertThat(builtin.systemPrompt()).isNotBlank();
      assertThat(builtin.maxOutputTokens()).isPositive();
    }
    assertThat(keys).hasSize(builtins.size());
    assertThat(kinds).containsExactlyInAnyOrder("TOPIC", "SCRIPT", "REWRITE", "HOOK", "METADATA");
    assertThat(BuiltinPrompts.topic().content()).contains("TITLE | ANGLE | SCORE");
    assertThat(BuiltinPrompts.script().content()).contains("[HOOK]").contains("[SHOT 1]");
    assertThat(BuiltinPrompts.script().content()).contains("SAY:").contains("SHOW:");
    // The script template asks for the negative action and forbids requesting lettering.
    assertThat(BuiltinPrompts.script().content())
        .contains("NOT:")
        .contains("never ask a SHOW line for lettering");
    assertThat(BuiltinPrompts.previousContents(BuiltinPrompts.SCRIPT_KEY))
        .hasSize(1)
        .allSatisfy(previous ->
            assertThat(previous)
                .as("the archived built-in is the wording that shipped before NOT:")
                .doesNotContain("NOT:")
                .contains("SHOW:"));
    assertThat(BuiltinPrompts.previousContents("no_such_key")).isEmpty();
    assertThat(BuiltinPrompts.rewrite().content()).contains("Rewrite the script below");
    assertThat(BuiltinPrompts.hook().content()).contains("alternative opening hook");
    assertThat(BuiltinPrompts.hook().content()).contains("twelve words or fewer");
    assertThat(BuiltinPrompts.metadata().content()).contains("[YOUTUBE]");
    assertThat(BuiltinPrompts.byKey(BuiltinPrompts.topic().templateKey())).isPresent();
    assertThat(BuiltinPrompts.byKey("missing")).isEmpty();
  }

  @Test
  void everyBuiltinBudgetFitsTheShippedDefaultOutputTokenCeiling() {
    // yippilo.providers.max-output-tokens defaults to 4000. A built-in budget above that ceiling
    // would make script generation (and therefore video creation) fail with
    // OUTPUT_TOKEN_CEILING_EXCEEDED before any provider call.
    assertThat(BuiltinPrompts.all())
        .allSatisfy(builtin -> assertThat(builtin.maxOutputTokens()).isLessThanOrEqualTo(4_000));
  }

  @Test
  void rendererReplacesKnownPlaceholdersAndLeavesUnknownOnesVisible() {
    String rendered =
        PromptRenderer.render(
            "Generate {{count}} topics for {{seriesName}} in {{language}} with {{missing}}",
            Map.of("count", "3", "seriesName", "Tech Brief", "language", "English"));
    assertThat(rendered).isEqualTo("Generate 3 topics for Tech Brief in English with {{missing}}");
    assertThat(PromptRenderer.render(null, Map.of())).isEmpty();
  }
}
