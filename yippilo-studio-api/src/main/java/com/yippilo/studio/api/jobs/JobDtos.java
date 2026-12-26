package com.yippilo.studio.api.jobs;

import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.shared.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request/response DTOs for background jobs (SRS §7.5, OpenAPI Job/JobPage schemas). */
public final class JobDtos {

  private JobDtos() {}

  public record JobResponse(
      UUID id,
      String jobType,
      String status,
      int progress,
      UUID entityId,
      String message,
      String queue,
      String error,
      int attempts,
      Instant createdAt,
      Instant updatedAt) {

    public static JobResponse from(BackgroundJob job) {
      return new JobResponse(
          job.id(),
          job.jobType(),
          job.status().name(),
          job.progress(),
          job.entityId(),
          job.message(),
          job.queue(),
          job.errorDetail(),
          job.attempts(),
          job.createdAt(),
          job.updatedAt());
    }
  }

  public record JobPageResponse(List<JobResponse> items, int page, int size, long totalElements) {

    public static JobPageResponse from(PageResult<BackgroundJob> page) {
      return new JobPageResponse(
          page.items().stream().map(JobResponse::from).toList(),
          page.page(),
          page.size(),
          page.totalElements());
    }
  }
}
