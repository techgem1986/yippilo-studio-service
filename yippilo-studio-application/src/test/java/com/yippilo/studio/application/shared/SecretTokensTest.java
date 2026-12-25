package com.yippilo.studio.application.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SecretTokensTest {

  @Test
  void generatesDistinctHighEntropyTokens() {
    String first = SecretTokens.generate();
    String second = SecretTokens.generate();

    assertThat(first).isNotEqualTo(second);
    assertThat(first).hasSizeGreaterThanOrEqualTo(43);
  }

  @Test
  void hashesTokensDeterministicallyWithoutRevealingThem() {
    String hash = SecretTokens.sha256Hex("raw-token-value");

    assertThat(hash).hasSize(64).doesNotContain("raw-token-value");
    assertThat(SecretTokens.sha256Hex("raw-token-value")).isEqualTo(hash);
    assertThat(SecretTokens.sha256Hex("other")).isNotEqualTo(hash);
  }
}
