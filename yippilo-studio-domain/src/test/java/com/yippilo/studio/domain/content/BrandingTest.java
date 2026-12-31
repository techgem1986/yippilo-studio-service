package com.yippilo.studio.domain.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class BrandingTest {

  @Test
  void brandingOffIgnoresNameAndLogo() {
    assertThat(Branding.of(false, "Ignored", UUID.randomUUID())).isEqualTo(Branding.NONE);
    assertThat(Branding.of(null, "Ignored", UUID.randomUUID())).isEqualTo(Branding.NONE);
    assertThat(Branding.NONE.enabled()).isFalse();
    assertThat(Branding.NONE.hasLogo()).isFalse();
  }

  @Test
  void brandingOnRequiresABrandNameAndKeepsTheOptionalLogo() {
    UUID logoId = UUID.randomUUID();
    Branding branding = Branding.of(true, "  Midnight Mysteries  ", logoId);

    assertThat(branding.enabled()).isTrue();
    assertThat(branding.name()).isEqualTo("Midnight Mysteries");
    assertThat(branding.hasLogo()).isTrue();
    assertThat(branding.logoAssetId()).isEqualTo(logoId);
    assertThat(Branding.of(true, "Midnight Mysteries", null).hasLogo()).isFalse();

    assertThatThrownBy(() -> Branding.of(true, "   ", logoId))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("brandName is required");
    assertThatThrownBy(() -> Branding.of(true, "x".repeat(81), null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("brandName must be at most 80");
  }

  @Test
  void partialUpdatesKeepExistingValuesAndTurningBrandingOffClearsThem() {
    UUID logoId = UUID.randomUUID();
    Branding branding = Branding.of(true, "Midnight Mysteries", logoId);

    assertThat(branding.with(null, "Other Brand", null).name()).isEqualTo("Other Brand");
    assertThat(branding.with(null, "Other Brand", null).logoAssetId()).isEqualTo(logoId);
    assertThat(branding.with(null, null, null)).isEqualTo(branding);
    assertThat(branding.with(false, null, null)).isEqualTo(Branding.NONE);
  }
}
