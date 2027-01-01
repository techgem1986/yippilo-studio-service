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

  // --- opening policy (P1.2, REQ-VQ-07) -------------------------------------------------------

  @Test
  void aNewBrandingRendersStoryFirstUnlessTheWelcomeFrameIsAskedFor() {
    Branding created = Branding.of(true, "Midnight Mysteries", null, null);

    assertThat(created.introEnabled()).isFalse();
    assertThat(created.opensWithWelcomeFrame()).isFalse();
    // The brand still travels with the video: the watermark and the end card stay.
    assertThat(created.enabled()).isTrue();

    Branding withIntro = Branding.of(true, "Midnight Mysteries", null, true);
    assertThat(withIntro.introEnabled()).isTrue();
    assertThat(withIntro.opensWithWelcomeFrame()).isTrue();
  }

  @Test
  void brandingOffCarriesNoOpeningPolicy() {
    Branding off = new Branding(false, "Ignored", UUID.randomUUID(), true);

    assertThat(off).isEqualTo(Branding.NONE);
    assertThat(off.introEnabled()).isFalse();
    assertThat(off.opensWithWelcomeFrame()).isFalse();
  }

  @Test
  void aPartialUpdateKeepsTheOpeningPolicyItDoesNotMention() {
    Branding withIntro = Branding.of(true, "Brand", null, true);

    Branding renamed = withIntro.with(null, "New name", null, null);
    assertThat(renamed.opensWithWelcomeFrame()).isTrue();
    assertThat(renamed.name()).isEqualTo("New name");

    Branding storyFirst = withIntro.with(null, null, null, false);
    assertThat(storyFirst.opensWithWelcomeFrame()).isFalse();
    assertThat(storyFirst.name()).isEqualTo("Brand");
  }

  @Test
  void theLegacyShapeStillOpensWithTheWelcomeFrame() {
    // Rows stored before the policy existed kept their welcome frame; the three-argument shape is
    // what that old data maps to.
    Branding legacy = new Branding(true, "Brand", null);

    assertThat(legacy.introEnabled()).isTrue();
    assertThat(legacy.opensWithWelcomeFrame()).isTrue();
  }
}
