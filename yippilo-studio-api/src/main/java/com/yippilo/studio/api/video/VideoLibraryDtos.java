package com.yippilo.studio.api.video;

import com.yippilo.studio.application.social.PublishNowService;
import com.yippilo.studio.application.video.VideoLibraryQueryService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** API views of the Video Library and the one-time publish endpoint. */
public final class VideoLibraryDtos {

  private VideoLibraryDtos() {}

  public record PublishTargetResponse(
      UUID jobId,
      String platform,
      UUID socialAccountId,
      String accountName,
      String status,
      String approvalStatus,
      String failureReason,
      Instant publishedAt,
      String externalPostId,
      int retryCount,
      Instant scheduledAt,
      boolean canRetry) {

    public static PublishTargetResponse from(VideoLibraryQueryService.PublishTarget target) {
      return new PublishTargetResponse(
          target.jobId(),
          target.platform(),
          target.socialAccountId(),
          target.accountName(),
          target.status(),
          target.approvalStatus(),
          target.failureReason(),
          target.publishedAt(),
          target.externalPostId(),
          target.retryCount(),
          target.scheduledAt(),
          target.canRetry());
    }
  }

  public record VideoLibraryItemResponse(
      UUID videoId,
      String title,
      String productionStatus,
      String aspectRatio,
      Double durationSeconds,
      boolean previewAvailable,
      boolean thumbnailAvailable,
      String failureReason,
      boolean canRetryRender,
      boolean canRetryPublish,
      Instant createdAt,
      Instant updatedAt,
      List<PublishTargetResponse> publishTargets) {

    public static VideoLibraryItemResponse from(VideoLibraryQueryService.LibraryItem item) {
      return new VideoLibraryItemResponse(
          item.videoId(),
          item.title(),
          item.productionStatus(),
          item.aspectRatio(),
          item.durationSeconds(),
          item.previewAvailable(),
          item.thumbnailAvailable(),
          item.failureReason(),
          item.canRetryRender(),
          item.canRetryPublish(),
          item.createdAt(),
          item.updatedAt(),
          item.publishTargets().stream().map(PublishTargetResponse::from).toList());
    }
  }

  public record PublishNowRequest(List<UUID> socialAccountIds) {}

  public record PublishNowTargetResponse(
      UUID jobId,
      UUID socialAccountId,
      String platform,
      String accountName,
      String status,
      boolean published,
      String detail,
      String title,
      String caption) {

    public static PublishNowTargetResponse from(PublishNowService.PublishOutcome outcome) {
      return new PublishNowTargetResponse(
          outcome.jobId(),
          outcome.socialAccountId(),
          outcome.platform(),
          outcome.accountName(),
          outcome.status(),
          outcome.published(),
          outcome.detail(),
          outcome.title(),
          outcome.caption());
    }
  }
}
