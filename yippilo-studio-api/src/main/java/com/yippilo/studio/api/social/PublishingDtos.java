package com.yippilo.studio.api.social;

import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.social.PublishingAttempt;
import com.yippilo.studio.domain.social.PublishingJob;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request/response DTOs for publishing jobs, attempts and calendar views (OpenAPI Publishing). */
public final class PublishingDtos {

  private PublishingDtos() {}

  public record PublishingJobResponse(
      UUID id,
      UUID userId,
      UUID videoProjectId,
      UUID socialAccountId,
      String platform,
      Instant scheduledAt,
      String status,
      String approvalStatus,
      String externalPostId,
      int retryCount,
      String lastError,
      String caption,
      String title,
      String privacy,
      Instant publishedAt,
      Instant createdAt,
      Instant updatedAt) {

    public static PublishingJobResponse from(PublishingJob job) {
      return new PublishingJobResponse(
          job.id(),
          job.userId(),
          job.videoProjectId(),
          job.socialAccountId(),
          job.platform().name(),
          job.scheduledAt(),
          job.status().name(),
          job.approvalStatus().name(),
          job.externalPostId(),
          job.retryCount(),
          job.lastError(),
          job.caption(),
          job.title(),
          job.privacy(),
          job.publishedAt(),
          job.createdAt(),
          job.updatedAt());
    }
  }

  public record PublishingAttemptResponse(
      UUID id,
      int attemptNumber,
      String status,
      String externalPostId,
      String detail,
      Instant startedAt,
      Instant finishedAt) {

    public static PublishingAttemptResponse from(PublishingAttempt attempt) {
      return new PublishingAttemptResponse(
          attempt.id(),
          attempt.attemptNumber(),
          attempt.status(),
          attempt.externalPostId(),
          attempt.detail(),
          attempt.startedAt(),
          attempt.finishedAt());
    }
  }

  public record PublishingJobDetailResponse(
      PublishingJobResponse job, List<PublishingAttemptResponse> attempts) {}

  public record PublishingJobPageResponse(
      List<PublishingJobResponse> items, int page, int size, long totalElements) {

    public static PublishingJobPageResponse from(PageResult<PublishingJob> page) {
      return new PublishingJobPageResponse(
          page.items().stream().map(PublishingJobResponse::from).toList(),
          page.page(),
          page.size(),
          page.totalElements());
    }
  }

  public record CreatePublishingJobRequest(
      @NotNull UUID videoProjectId,
      @NotNull UUID socialAccountId,
      @NotNull Instant scheduledAt,
      @Size(max = 2200) String caption,
      @Size(max = 255) String title,
      String privacy,
      Boolean requireApproval,
      @Size(max = 190) String idempotencyKey) {}

  public record RescheduleRequest(@NotNull Instant scheduledAt) {}

  public record ReasonRequest(@Size(max = 500) String reason) {}

  public record ReconcileUploadRequest(@NotNull Boolean published, String externalPostId, String reason) {}
}
