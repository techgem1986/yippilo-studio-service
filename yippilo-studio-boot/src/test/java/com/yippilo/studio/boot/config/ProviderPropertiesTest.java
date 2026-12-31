package com.yippilo.studio.boot.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.content.BuiltinPrompts;
import org.junit.jupiter.api.Test;

class ProviderPropertiesTest {

  @Test
  void defaultOutputTokenCeilingCoversEveryBuiltinPromptBudget() {
    // A built-in budget above the default ceiling makes script generation (and therefore video
    // creation) fail with OUTPUT_TOKEN_CEILING_EXCEEDED before any provider call.
    long ceiling = new ProviderProperties().getMaxOutputTokens();
    assertThat(BuiltinPrompts.all())
        .allSatisfy(
            builtin -> assertThat((long) builtin.maxOutputTokens()).isLessThanOrEqualTo(ceiling));
  }
}
