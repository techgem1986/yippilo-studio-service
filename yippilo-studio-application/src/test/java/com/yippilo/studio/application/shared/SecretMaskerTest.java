package com.yippilo.studio.application.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SecretMaskerTest {

  @Test
  void masksSecretsAndKeepsOnlyShortPrefixAndSuffix() {
    String masked = SecretMasker.mask("sk-live-supersecret-1234");

    assertThat(masked).startsWith("sk-l").endsWith("1234");
    assertThat(masked).doesNotContain("supersecret");
    assertThat(masked).isEqualTo("sk-l\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u20221234");
  }

  @Test
  void masksShortAndBlankSecretsCompletely() {
    assertThat(SecretMasker.mask("short"))
        .isEqualTo("\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022");
    assertThat(SecretMasker.mask(null))
        .isEqualTo("\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022");
    assertThat(SecretMasker.mask("   "))
        .isEqualTo("\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022");
  }
}
