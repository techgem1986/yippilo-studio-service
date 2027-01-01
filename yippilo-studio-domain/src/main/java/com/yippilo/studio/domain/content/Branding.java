package com.yippilo.studio.domain.content;

import java.util.UUID;

/**
 * Optional brand identity for a video, chosen in the last step of the guided journey. When enabled
 * the rendered video keeps the brand name as a watermark in the top-right corner and closes with a
 * "Like &amp; Follow" frame. A branded video opens story-first by default — the first scene is
 * visible from the first frame (REQ-VQ-07) — and only opens with the two-second welcome frame (logo
 * + brand name) when {@code introEnabled} is set; that policy is per series so existing series and
 * projects keep rendering as they did before the policy existed.
 *
 * <p>A brand name is mandatory once branding is enabled; the logo is optional.
 */
public record Branding(boolean enabled, String name, UUID logoAssetId, boolean introEnabled) {

  /** Branding off: the video renders exactly as authored. */
  public static final Branding NONE = new Branding(false, null, null, false);

  public static final int MAX_NAME_LENGTH = 80;

  public Branding {
    name = name == null || name.isBlank() ? null : name.trim();
    if (name != null && name.length() > MAX_NAME_LENGTH) {
      throw new IllegalArgumentException(
          "brandName must be at most " + MAX_NAME_LENGTH + " characters");
    }
    if (enabled && name == null) {
      throw new IllegalArgumentException("brandName is required when branding is enabled");
    }
    if (!enabled) {
      name = null;
      logoAssetId = null;
      introEnabled = false;
    }
  }

  /** Legacy shape: a branded video that opens with the welcome frame before the story. */
  public Branding(boolean enabled, String name, UUID logoAssetId) {
    this(enabled, name, logoAssetId, enabled);
  }

  /** True when a logo asset was supplied (only possible while branding is enabled). */
  public boolean hasLogo() {
    return logoAssetId != null;
  }

  /**
   * True when the render opens with the welcome frame before the first scene. Story-first (the
   * default) leaves this false: the first story beat is visible from the first frame and the brand
   * only appears as the watermark and the closing card.
   */
  public boolean opensWithWelcomeFrame() {
    return enabled && introEnabled;
  }

  /**
   * Branding from a request: enabled with the given name, logo and opening policy, or {@link #NONE}
   * when the flag is not set. A null flag keeps branding off; a null {@code introEnabled} means
   * story-first, which is the default for a newly created series.
   */
  public static Branding of(Boolean enabled, String name, UUID logoAssetId, Boolean introEnabled) {
    return Boolean.TRUE.equals(enabled)
        ? new Branding(true, name, logoAssetId, Boolean.TRUE.equals(introEnabled))
        : NONE;
  }

  /** Branding from a request without an opening policy: story-first. */
  public static Branding of(Boolean enabled, String name, UUID logoAssetId) {
    return of(enabled, name, logoAssetId, null);
  }

  /** Merges a partial update over this branding; null members keep the current value. */
  public Branding with(
      Boolean newEnabled, String newName, UUID newLogoAssetId, Boolean newIntroEnabled) {
    boolean nextEnabled = newEnabled == null ? enabled : newEnabled;
    String nextName = newName == null ? name : newName;
    UUID nextLogo = newLogoAssetId == null ? logoAssetId : newLogoAssetId;
    boolean nextIntro = newIntroEnabled == null ? introEnabled : newIntroEnabled;
    return of(nextEnabled, nextName, nextLogo, nextIntro);
  }

  /** Merges a partial update that does not change the opening policy. */
  public Branding with(Boolean newEnabled, String newName, UUID newLogoAssetId) {
    return with(newEnabled, newName, newLogoAssetId, null);
  }
}
