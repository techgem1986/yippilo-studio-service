package com.yippilo.studio.domain.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProviderTest {

  private static final UUID ID = UUID.randomUUID();
  private static final UUID WORKSPACE_ID = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

  private Provider provider() {
    return new Provider(
        ID,
        WORKSPACE_ID,
        "google_gemini",
        " Google Gemini ",
        "Google",
        "https://generativelanguage.googleapis.com/",
        AuthType.API_KEY,
        true,
        false,
        List.of(Capability.TEXT, Capability.IMAGE, Capability.TEXT),
        HealthStatus.UNKNOWN,
        null,
        null,
        null,
        NOW);
  }

  @Test
  void normalisesNameVendorUrlAndCapabilities() {
    Provider provider = provider();
    assertThat(provider.providerName()).isEqualTo("Google Gemini");
    assertThat(provider.baseUrl()).isEqualTo("https://generativelanguage.googleapis.com");
    assertThat(provider.supportedCapabilities()).containsExactly(Capability.TEXT, Capability.IMAGE);
    assertThat(provider.supports(Capability.TEXT)).isTrue();
    assertThat(provider.supports(Capability.MUSIC)).isFalse();
  }

  @Test
  void rejectsInvalidProviderCodeAndUrl() {
    assertThatThrownBy(() ->
            new Provider(
                ID,
                WORKSPACE_ID,
                "Bad Code!",
                "Name",
                "",
                "https://example.test",
                AuthType.API_KEY,
                true,
                false,
                List.of(Capability.TEXT),
                HealthStatus.UNKNOWN,
                null,
                null,
                null,
                NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new Provider(
                ID,
                WORKSPACE_ID,
                "valid_code",
                "Name",
                "",
                "ftp://example.test",
                AuthType.API_KEY,
                true,
                false,
                List.of(Capability.TEXT),
                HealthStatus.UNKNOWN,
                null,
                null,
                null,
                NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void updatesEnabledStateAndHealth() {
    Provider disabled = provider().withEnabled(false);
    assertThat(disabled.enabled()).isFalse();
    Provider healthy =
        disabled.withHealth(HealthStatus.HEALTHY, 240, NOW, "models endpoint reachable");
    assertThat(healthy.health()).isEqualTo(HealthStatus.HEALTHY);
    assertThat(healthy.healthLatencyMs()).isEqualTo(240);
    assertThat(healthy.healthCheckedAt()).isEqualTo(NOW);
    assertThat(healthy.enabled()).isFalse();
  }
}
