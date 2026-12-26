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
    assertThat(BuiltinPrompts.script().content()).contains("Begin the response with [HOOK]");
    assertThat(BuiltinPrompts.rewrite().content()).contains("Rewrite the script below");
    assertThat(BuiltinPrompts.hook().content()).contains("alternative opening hook");
    assertThat(BuiltinPrompts.metadata().content()).contains("[YOUTUBE]");
    assertThat(BuiltinPrompts.byKey(BuiltinPrompts.topic().templateKey())).isPresent();
    assertThat(BuiltinPrompts.byKey("missing")).isEmpty();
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
