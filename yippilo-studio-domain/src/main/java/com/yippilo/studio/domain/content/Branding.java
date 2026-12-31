package com.yippilo.studio.domain.content;

import java.util.UUID;

/**
 * Optional brand identity for a video, chosen in the last step of the guided journey. When enabled
 * the rendered video opens with a welcome frame carrying the brand name (and the logo when one was
 * supplied), keeps the brand name as a watermark in the top-right corner and closes with a "Like
 * &amp; Follow" frame.
 *
 * <p>A brand name is mandatory once branding is enabled; the logo is optional.
 */
public record Branding(boolean enabled, String name, UUID logoAssetId) {

  /** Branding off: the video renders exactly as authored. */
  public static final Branding NONE = new Branding(false, null, null);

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
    }
  }

  /** True when a logo asset was supplied (only possible while branding is enabled). */
  public boolean hasLogo() {
    return logoAssetId != null;
  }

  /**
   * Branding from a request: enabled with the given name and logo, or {@link #NONE} when the flag
   * is not set. A null flag keeps branding off.
   */
  public static Branding of(Boolean enabled, String name, UUID logoAssetId) {
    return Boolean.TRUE.equals(enabled) ? new Branding(true, name, logoAssetId) : NONE;
  }

  /** Merges a partial update over this branding; null members keep the current value. */
  public Branding with(Boolean newEnabled, String newName, UUID newLogoAssetId) {
    boolean nextEnabled = newEnabled == null ? enabled : newEnabled;
    String nextName = newName == null ? name : newName;
    UUID nextLogo = newLogoAssetId == null ? logoAssetId : newLogoAssetId;
    return of(nextEnabled, nextName, nextLogo);
  }
}
