package com.yippilo.studio.domain.social;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A publishing job for one video project on one social account (FR-SOC-012..015, FR-AUTO-010).
 * Status transitions are explicit: scheduling with an approval gate yields APPROVAL_REQUIRED;
 * approval schedules it; publishing moves through PUBLISHING to PUBLISHED or FAILED; a failed job
 * may be retried after remote reconciliation; a cancelled or published job is terminal.
 */
public record PublishingJob(
    UUID id,
    UUID workspaceId,
    UUID videoProjectId,
    UUID socialAccountId,
    SocialPlatform platform,
    Instant scheduledAt,
    PublishingStatus status,
    ApprovalStatus approvalStatus,
    String externalPostId,
    int retryCount,
    String lastError,
    String caption,
    String title,
    String privacy,
    String idempotencyKey,
    Instant publishedAt,
    UUID createdBy,
    Instant createdAt,
    Instant updatedAt) {

  public static final int MAX_CAPTION = PublishingPayloadRules.MAX_CAPTION_LENGTH;
  public static final int MAX_TITLE = PublishingPayloadRules.MAX_FACEBOOK_TITLE_LENGTH;

  public PublishingJob {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(videoProjectId, "videoProjectId");
    Objects.requireNonNull(socialAccountId, "socialAccountId");
    Objects.requireNonNull(platform, "platform");
    Objects.requireNonNull(scheduledAt, "scheduledAt");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(approvalStatus, "approvalStatus");
    caption = caption == null ? "" : caption.trim();
    if (caption.length() > MAX_CAPTION) {
      throw new IllegalArgumentException("caption must be at most " + MAX_CAPTION + " characters");
    }
    title = title == null || title.isBlank() ? null : title.trim();
    if (title != null && title.length() > MAX_TITLE) {
      throw new IllegalArgumentException("title must be at most " + MAX_TITLE + " characters");
    }
    privacy = privacy == null ? PublishingPayloadRules.DEFAULT_PRIVACY : privacy.trim();
    if (retryCount < 0) {
      throw new IllegalArgumentException("retryCount must be >= 0");
    }
    externalPostId =
        externalPostId == null || externalPostId.isBlank() ? null : externalPostId.trim();
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public boolean isTerminal() {
    return status == PublishingStatus.PUBLISHED || status == PublishingStatus.CANCELLED;
  }

  public PublishingJob withStatus(PublishingStatus newStatus, Instant now) {
    return copy(newStatus, approvalStatus, externalPostId, retryCount, lastError, publishedAt, now);
  }

  public PublishingJob withApproval(ApprovalStatus newApproval, Instant now) {
    return copy(status, newApproval, externalPostId, retryCount, lastError, publishedAt, now);
  }

  public PublishingJob withSchedule(Instant newScheduledAt, Instant now) {
    return new PublishingJob(
        id,
        workspaceId,
        videoProjectId,
        socialAccountId,
        platform,
        newScheduledAt,
        status,
        approvalStatus,
        externalPostId,
        retryCount,
        lastError,
        caption,
        title,
        privacy,
        idempotencyKey,
        publishedAt,
        createdBy,
        createdAt,
        now);
  }

  public PublishingJob failed(String error, Instant now) {
    return copy(
        PublishingStatus.FAILED,
        approvalStatus,
        externalPostId,
        retryCount,
        error == null || error.isBlank() ? "PUBLISH_FAILED" : error,
        publishedAt,
        now);
  }

  public PublishingJob published(String postId, Instant now) {
    return copy(PublishingStatus.PUBLISHED, approvalStatus, postId, retryCount, null, now, now);
  }

  private PublishingJob copy(
      PublishingStatus newStatus,
      ApprovalStatus newApproval,
      String newExternalPostId,
      int newRetryCount,
      String newLastError,
      Instant newPublishedAt,
      Instant now) {
    return new PublishingJob(
        id,
        workspaceId,
        videoProjectId,
        socialAccountId,
        platform,
        scheduledAt,
        newStatus,
        newApproval,
        newExternalPostId,
        newRetryCount,
        newLastError,
        caption,
        title,
        privacy,
        idempotencyKey,
        newPublishedAt,
        createdBy,
        createdAt,
        now);
  }
}
