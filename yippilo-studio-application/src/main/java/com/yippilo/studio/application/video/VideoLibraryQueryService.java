package com.yippilo.studio.application.video;

import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.application.video.port.VideoLibraryRepository;
import com.yippilo.studio.application.video.port.VideoLibraryRepository.PublishTargetRow;
import com.yippilo.studio.application.video.port.VideoLibraryRepository.VideoRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Video Library read model: every generated video of the acting account with its preview
 * availability, render failure reason, per-account publishing targets (platform, account name,
 * status, failure reason) and the retry affordances the screen offers.
 */
public final class VideoLibraryQueryService {

  /** One publishing target of a video (an account it was sent / is scheduled to). */
  public record PublishTarget(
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
      boolean canRetry) {}

  /** One Video Library row. */
  public record LibraryItem(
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
      List<PublishTarget> publishTargets) {}

  private static final int DEFAULT_LIMIT = 50;
  private static final int MAX_LIMIT = 200;

  private final VideoLibraryRepository repository;

  public VideoLibraryQueryService(VideoLibraryRepository repository) {
    this.repository = repository;
  }

  public List<LibraryItem> list(
      UUID actorUserId, UUID userId, String statusFilter, String platformFilter, Integer limit) {
    OwnerGuard.requireOwner(userId, actorUserId);
    int safeLimit = limit == null ? DEFAULT_LIMIT : Math.min(Math.max(1, limit), MAX_LIMIT);
    List<VideoRow> rows = repository.listVideos(userId, safeLimit);
    if (rows.isEmpty()) {
      return List.of();
    }
    List<UUID> videoIds = rows.stream().map(VideoRow::videoId).toList();
    Map<UUID, List<PublishTargetRow>> targetsByVideo = new LinkedHashMap<>();
    for (PublishTargetRow target : repository.listPublishTargets(userId, videoIds)) {
      targetsByVideo.computeIfAbsent(target.videoProjectId(), key -> new ArrayList<>()).add(target);
    }
    String status = upper(statusFilter);
    String platform = upper(platformFilter);
    List<LibraryItem> items = new ArrayList<>(rows.size());
    for (VideoRow row : rows) {
      List<PublishTarget> targets =
          targetsByVideo.getOrDefault(row.videoId(), List.of()).stream()
              .map(VideoLibraryQueryService::toTarget)
              .toList();
      if (status != null && !status.equals(row.productionStatus())) {
        continue;
      }
      if (platform != null
          && targets.stream().noneMatch(target -> platform.equals(target.platform()))) {
        continue;
      }
      boolean canRetryRender =
          "FAILED".equals(row.productionStatus())
              && !row.hasPreview()
              && row.renderFailureReason() != null;
      boolean canRetryPublish = targets.stream().anyMatch(PublishTarget::canRetry);
      items.add(
          new LibraryItem(
              row.videoId(),
              row.title(),
              row.productionStatus(),
              row.aspectRatio(),
              row.durationSeconds(),
              row.hasPreview(),
              row.hasThumbnail(),
              row.renderFailureReason(),
              canRetryRender,
              canRetryPublish,
              row.createdAt(),
              row.updatedAt(),
              targets));
    }
    return items;
  }

  private static PublishTarget toTarget(PublishTargetRow row) {
    boolean canRetry = "FAILED".equals(row.status());
    return new PublishTarget(
        row.jobId(),
        row.platform(),
        row.socialAccountId(),
        row.accountName(),
        row.status(),
        row.approvalStatus(),
        row.failureReason(),
        row.publishedAt(),
        row.externalPostId(),
        row.retryCount(),
        row.scheduledAt(),
        canRetry);
  }

  private static String upper(String value) {
    return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
  }
}
