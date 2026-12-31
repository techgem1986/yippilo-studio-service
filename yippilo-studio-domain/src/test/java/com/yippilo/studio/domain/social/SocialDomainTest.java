package com.yippilo.studio.domain.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SocialDomainTest {

  private static final Instant NOW = Instant.parse("2026-12-26T10:00:00Z");

  @Test
  void payloadRulesValidatePrivacyCaptionHashtagsAndEligibility() {
    assertThat(PublishingPayloadRules.normalizePrivacy(SocialPlatform.YOUTUBE, null))
        .isEqualTo("PRIVATE");
    assertThat(PublishingPayloadRules.normalizePrivacy(SocialPlatform.YOUTUBE, "unlisted"))
        .isEqualTo("UNLISTED");
    assertThatThrownBy(
            () -> PublishingPayloadRules.normalizePrivacy(SocialPlatform.YOUTUBE, "SECRET"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(PublishingPayloadRules.validateCaption(SocialPlatform.INSTAGRAM, "a".repeat(2201)))
        .isPresent();
    assertThat(PublishingPayloadRules.validateCaption(SocialPlatform.INSTAGRAM, "a".repeat(2200)))
        .isEmpty();
    String manyTags = String.join(" ", java.util.Collections.nCopies(31, "#tag"));
    assertThat(PublishingPayloadRules.validateCaption(SocialPlatform.INSTAGRAM, manyTags))
        .isPresent();
    assertThat(PublishingPayloadRules.hashtagCount("hello #one #two")).isEqualTo(2);
    assertThat(PublishingPayloadRules.instagramReelEligible("BUSINESS")).isTrue();
    assertThat(PublishingPayloadRules.instagramReelEligible("PERSONAL")).isFalse();
    assertThat(PublishingPayloadRules.facebookReelEligible("PAGE")).isTrue();
    assertThat(PublishingPayloadRules.facebookReelEligible("PROFILE")).isFalse();
  }

  @Test
  void jobTransitionsAndAccountConnectionStateAreExplicit() {
    PublishingJob job =
        new PublishingJob(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            SocialPlatform.YOUTUBE,
            NOW,
            PublishingStatus.APPROVAL_REQUIRED,
            ApprovalStatus.PENDING,
            null,
            0,
            null,
            "caption",
            "title",
            "PRIVATE",
            "key-1",
            null,
            UUID.randomUUID(),
            NOW,
            NOW);
    PublishingJob approved =
        job.withApproval(ApprovalStatus.APPROVED, NOW).withStatus(PublishingStatus.SCHEDULED, NOW);
    assertThat(approved.status()).isEqualTo(PublishingStatus.SCHEDULED);
    assertThat(approved.approvalStatus()).isEqualTo(ApprovalStatus.APPROVED);
    PublishingJob published = approved.published("ext-1", NOW.plusSeconds(5));
    assertThat(published.status()).isEqualTo(PublishingStatus.PUBLISHED);
    assertThat(published.externalPostId()).isEqualTo("ext-1");
    assertThat(published.isTerminal()).isTrue();
    assertThat(published.publishedAt()).isEqualTo(NOW.plusSeconds(5));

    SocialAccount account =
        new SocialAccount(
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            SocialPlatform.YOUTUBE,
            "channel-1",
            "My Channel",
            "CHANNEL",
            AuthorizationStatus.CONNECTED,
            java.util.List.of("youtube.upload"),
            new byte[] {1, 2, 3},
            null,
            "k1",
            NOW.minusSeconds(60),
            UUID.randomUUID(),
            null,
            NOW,
            NOW);
    assertThat(account.isConnected(NOW)).isFalse(); // token expiry in the past
    assertThat(account.withStatus(AuthorizationStatus.EXPIRED, "expired", NOW).isConnected(NOW))
        .isFalse();
    assertThat(
            new SocialAccount(
                    account.id(),
                    account.userId(),
                    null,
                    account.platform(),
                    "c",
                    "n",
                    "CHANNEL",
                    AuthorizationStatus.CONNECTED,
                    java.util.List.of(),
                    new byte[] {1},
                    null,
                    "k1",
                    NOW.plusSeconds(600),
                    null,
                    null,
                    NOW,
                    NOW)
                .isConnected(NOW))
        .isTrue();
    assertThat(SocialPlatform.parse("youtube")).contains(SocialPlatform.YOUTUBE);
    assertThat(SocialPlatform.parse("FACEBOOK")).contains(SocialPlatform.FACEBOOK);
    assertThat(SocialPlatform.parse("tiktok")).isEmpty();
  }
}
