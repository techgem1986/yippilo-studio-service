package com.yippilo.studio.application.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ProviderLimitsTest {

  @Test
  void rejectsNonPositiveCeilingsAndNegativeBackoff() {
    assertThatThrownBy(() -> new ProviderLimits(0, 2000, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("maxInputTokens");
    assertThatThrownBy(() -> new ProviderLimits(1000, 0, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("maxOutputTokens");
    assertThatThrownBy(() -> new ProviderLimits(1000, 2000, Duration.ofMillis(-1)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("retryBackoff");
  }

  @Test
  void clampOutputTokensKeepsBuiltinBudgetsWithinTheConfiguredCeiling() {
    ProviderLimits roomy = new ProviderLimits(8000, 4000, Duration.ZERO);
    assertThat(roomy.clampOutputTokens(2400)).isEqualTo(2400);

    ProviderLimits tight = new ProviderLimits(8000, 2000, Duration.ZERO);
    assertThat(tight.clampOutputTokens(2400)).isEqualTo(2000);
    assertThat(tight.clampOutputTokens(1)).isEqualTo(1);
    assertThat(tight.clampOutputTokens(0)).isEqualTo(1);
  }
}
