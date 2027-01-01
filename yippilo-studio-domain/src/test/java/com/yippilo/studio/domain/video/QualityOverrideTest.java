package com.yippilo.studio.domain.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** An override records who chose to publish a held render and what was overridden (P3.3). */
class QualityOverrideTest {

  private static QualityOverride override(String blockingCodes, String reason) {
    return new QualityOverride(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        "3",
        blockingCodes,
        reason,
        UUID.randomUUID(),
        Instant.parse("2027-01-01T09:00:00Z"));
  }

  @Test
  void anOverrideNeedsABoundedReason() {
    assertThat(override("CAPTION_OVERLAP", "  reviewed by hand  ").reason())
        .isEqualTo("reviewed by hand");

    assertThatThrownBy(() -> override("CAPTION_OVERLAP", "   "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("needs a reason");
    assertThatThrownBy(() -> override("CAPTION_OVERLAP", "x".repeat(501)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("at most 500");
  }

  @Test
  void anOverrideKeepsTheCodesItOverrode() {
    QualityOverride recorded = override("CAPTION_OVERLAP, VISUAL_PACING", "captions re-read");

    assertThat(recorded.blockingCodes()).isEqualTo("CAPTION_OVERLAP, VISUAL_PACING");
    assertThat(recorded.reportCheckVersion()).isEqualTo("3");
  }
}
