package com.yippilo.studio.application.media;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VisualPromptSanitizerTest {

  @Test
  void neutralisesFlaggedWordingAndKeepsTheShot() {
    String softened =
        VisualPromptSanitizer.soften(
            "A bloodied knight holding a sword — anime still, single full-bleed frame, no text");

    assertThat(softened)
        .isEqualTo(
            "A weathered knight holding a prop — anime still, single full-bleed frame, no text");
  }

  @Test
  void aPromptWithNothingFlaggedIsReturnedUnchanged() {
    String prompt = "A wide shot of a warm living room at dawn — cinematic still";

    assertThat(VisualPromptSanitizer.soften(prompt)).isSameAs(prompt);
  }

  @Test
  void dropsFlaggedWordsThatHaveNoNeutralEquivalent() {
    assertThat(VisualPromptSanitizer.soften("a neon sign over a porn studio"))
        .isEqualTo("a neon sign over a studio");
  }

  @Test
  void rewritesWholeWordsOnlySoCameraTermsSurvive() {
    // "shot" is a camera word in every scene prompt ("wide shot"): only flagged whole words change.
    assertThat(VisualPromptSanitizer.soften("a wide shot of a quiet shutter door"))
        .isEqualTo("a wide shot of a quiet shutter door");
    assertThat(VisualPromptSanitizer.soften("a shotgun shack")).isEqualTo("a prop shack");
  }

  @Test
  void capitalisationOfTheOriginalWordIsKept() {
    assertThat(VisualPromptSanitizer.soften("Blood moon over a quiet village"))
        .isEqualTo("Crimson moon over a quiet village");
  }

  @Test
  void missingOrBlankPromptsAreReturnedAsGiven() {
    assertThat(VisualPromptSanitizer.soften(null)).isNull();
    assertThat(VisualPromptSanitizer.soften("   ")).isEqualTo("   ");
  }
}
