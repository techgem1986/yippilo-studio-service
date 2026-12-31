package com.yippilo.studio.application.video.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Read model for the Video Library screen (generated and published videos of one account). */
public interface VideoLibraryRepository {

  /** One video project with its latest render facts. */
  record VideoRow(
      UUID videoId,
      String title,
      String productionStatus,
      String aspectRatio,
      Double durationSeconds,
      boolean hasPreview,
      boolean hasThumbnail,
      String renderFailureReason,
      Instant createdAt,
      Instant updatedAt) {}

  /** One publishing job targeting a social account. */
  record PublishTargetRow(
      UUID jobId,
      UUID videoProjectId,
      String platform,
      UUID socialAccountId,
      String accountName,
      String status,
      String approvalStatus,
      String failureReason,
      Instant publishedAt,
      String externalPostId,
      int retryCount,
      Instant scheduledAt) {}

  List<VideoRow> listVideos(UUID userId, int limit);

  List<PublishTargetRow> listPublishTargets(UUID userId, List<UUID> videoProjectIds);
}
