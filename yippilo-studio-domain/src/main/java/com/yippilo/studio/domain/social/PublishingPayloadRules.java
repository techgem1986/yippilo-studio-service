package com.yippilo.studio.domain.social;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;

/**
 * Platform-specific publishing rules (FR-SOC-003/006/008/009): metadata limits, privacy values,
 * eligibility hints and caption/hashtag constraints applied before a provider upload begins.
 */
public final class PublishingPayloadRules {

  /** Upper bound Instagram accepts for a caption (also used for Facebook page descriptions). */
  public static final int MAX_CAPTION_LENGTH = 2200;

  public static final int MAX_YOUTUBE_TITLE_LENGTH = 100;
  public static final int MAX_FACEBOOK_TITLE_LENGTH = 255;
  public static final int MAX_HASHTAGS = 30;
  public static final String DEFAULT_PRIVACY = "PRIVATE";

  private PublishingPayloadRules() {}

  /** Validates privacy for the target platform; YouTube accepts PUBLIC/UNLISTED/PRIVATE. */
  public static String normalizePrivacy(SocialPlatform platform, String privacy) {
    if (privacy == null || privacy.isBlank()) {
      return DEFAULT_PRIVACY;
    }
    String normalized = privacy.trim().toUpperCase(Locale.ROOT);
    if (!normalized.matches("PRIVATE|UNLISTED|PUBLIC")) {
      throw new IllegalArgumentException("privacy must be PRIVATE, UNLISTED or PUBLIC");
    }
    if (platform == SocialPlatform.INSTAGRAM
        && !normalized.equals("PUBLIC")
        && !normalized.equals("PRIVATE")) {
      throw new IllegalArgumentException("Instagram supports PUBLIC or PRIVATE privacy");
    }
    return normalized;
  }

  public static Optional<String> validateCaption(SocialPlatform platform, String caption) {
    if (caption == null) {
      return Optional.empty();
    }
    String trimmed = caption.trim();
    if (trimmed.length() > MAX_CAPTION_LENGTH) {
      return Optional.of("caption must be at most " + MAX_CAPTION_LENGTH + " characters");
    }
    long hashtags = hashtagCount(trimmed);
    if (hashtags > MAX_HASHTAGS) {
      return Optional.of("captions may contain at most " + MAX_HASHTAGS + " hashtags");
    }
    return Optional.empty();
  }

  public static long hashtagCount(String text) {
    if (text == null || text.isBlank()) {
      return 0;
    }
    long count = 0;
    for (String token : text.split("\\s+")) {
      if (token.startsWith("#") && token.length() > 1) {
        count++;
      }
    }
    return count;
  }

  public static boolean instagramReelEligible(String accountType) {
    return accountType != null
        && (accountType.equalsIgnoreCase("BUSINESS")
            || accountType.equalsIgnoreCase("CREATOR")
            || accountType.equalsIgnoreCase("PROFESSIONAL"));
  }

  public static boolean facebookReelEligible(String accountType) {
    return accountType != null
        && (accountType.equalsIgnoreCase("PAGE") || accountType.equalsIgnoreCase("REELS"));
  }

  public static boolean videoWithinPlatformDuration(SocialPlatform platform, BigDecimal seconds) {
    if (seconds == null) {
      return true;
    }
    return switch (platform) {
      case YOUTUBE ->
          seconds.compareTo(new BigDecimal("60")) <= 0
              ? true
              : seconds.compareTo(new BigDecimal("43200")) <= 0;
      case INSTAGRAM -> seconds.compareTo(new BigDecimal("180")) <= 0;
      case FACEBOOK -> seconds.compareTo(new BigDecimal("14400")) <= 0;
    };
  }
}
