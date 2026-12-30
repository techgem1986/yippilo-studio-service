package com.yippilo.studio.application.jobs;

import com.yippilo.studio.application.jobs.port.BackgroundJobRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.jobs.JobStatus;
import com.yippilo.studio.domain.shared.PageResult;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Durable background job state machine (SRS §7.5, FR-AUTO-011). Generation use cases claim a job
 * before calling a paid provider so idempotency keys replay completed work without a second charge
 * and failed jobs can be retried safely. Phase 4 runs jobs inline; the worker profile takes over
 * asynchronous dispatch in later phases.
 */
public final class JobService {

  /** Inputs required to start or replay a job. */
  public record JobStartCommand(
      UUID workspaceId,
      UUID actorUserId,
      String jobType,
      String queue,
      UUID entityId,
      String idempotencyKey) {}

  /** A claimed job plus whether its idempotency key replayed an already-succeeded job. */
  public record JobClaim(BackgroundJob job, boolean replayed) {}

  private final BackgroundJobRepository jobRepository;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public JobService(BackgroundJobRepository jobRepository, IdGenerator idGenerator, Clock clock) {
    this.jobRepository = jobRepository;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public JobClaim claim(JobStartCommand command) {
    if (command.workspaceId() == null) {
      throw ApplicationException.validation("INVALID_WORKSPACE", "Workspace is required.");
    }
    if (command.jobType() == null || command.jobType().isBlank()) {
      throw ApplicationException.validation("INVALID_JOB_TYPE", "Job type is required.");
    }
    String jobType = command.jobType().trim();
    String key = namespacedKey(command);
    Instant now = clock.instant();
    Optional<BackgroundJob> existing = jobRepository.findByIdempotencyKey(key);
    if (existing.isPresent()) {
      return handleExisting(existing.get(), command, key, now);
    }
    BackgroundJob fresh;
    try {
      fresh =
          new BackgroundJob(
              idGenerator.nextId(),
              command.workspaceId(),
              jobType,
              command.queue(),
              JobStatus.QUEUED,
              0,
              command.entityId(),
              key,
              null,
              null,
              0,
              now,
              now);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_JOB", exception.getMessage());
    }
    Optional<BackgroundJob> clash = jobRepository.insertIfAbsent(fresh);
    if (clash.isPresent()) {
      return handleExisting(clash.get(), command, key, now);
    }
    if (!jobRepository.claimForRun(fresh.id(), now)) {
      throw ApplicationException.conflict(
          "JOB_IN_PROGRESS", "The job was claimed by another worker; retry shortly.");
    }
    return new JobClaim(reload(fresh.id()), false);
  }

  private JobClaim handleExisting(
      BackgroundJob existing, JobStartCommand command, String key, Instant now) {
    if (!existing.workspaceId().equals(command.workspaceId())
        || !existing.jobType().equals(command.jobType().trim())) {
      throw ApplicationException.conflict(
          "IDEMPOTENCY_KEY_REUSED", "This idempotency key was already used for a different job.");
    }
    if (existing.status() == JobStatus.SUCCEEDED) {
      return new JobClaim(existing, true);
    }
    if (existing.status() == JobStatus.QUEUED || existing.status() == JobStatus.FAILED) {
      if (!jobRepository.claimForRun(existing.id(), now)) {
        throw ApplicationException.conflict(
            "JOB_IN_PROGRESS", "The job is already running; retry shortly.");
      }
      return new JobClaim(reload(existing.id()), false);
    }
    throw ApplicationException.conflict(
        "JOB_IN_PROGRESS",
        "Job "
            + existing.id()
            + " is "
            + existing.status().name().toLowerCase(Locale.ROOT)
            + " and cannot be claimed again.");
  }

  /**
   * Inserts a QUEUED job (or requeues a FAILED job) without marking it RUNNING, so a RabbitMQ
   * worker consumer can claim and execute it asynchronously. Already-succeeded, queued, or running
   * jobs return {@code replayed=true} to avoid duplicate queue deliveries.
   */
  public JobClaim enqueue(JobStartCommand command) {
    if (command.workspaceId() == null) {
      throw ApplicationException.validation("INVALID_WORKSPACE", "Workspace is required.");
    }
    if (command.jobType() == null || command.jobType().isBlank()) {
      throw ApplicationException.validation("INVALID_JOB_TYPE", "Job type is required.");
    }
    String jobType = command.jobType().trim();
    String key = namespacedKey(command);
    Instant now = clock.instant();
    Optional<BackgroundJob> existing = jobRepository.findByIdempotencyKey(key);
    if (existing.isPresent()) {
      return handleExistingForEnqueue(existing.get(), command, now);
    }
    BackgroundJob fresh;
    try {
      fresh =
          new BackgroundJob(
              idGenerator.nextId(),
              command.workspaceId(),
              jobType,
              command.queue(),
              JobStatus.QUEUED,
              0,
              command.entityId(),
              key,
              null,
              null,
              0,
              now,
              now);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_JOB", exception.getMessage());
    }
    Optional<BackgroundJob> clash = jobRepository.insertIfAbsent(fresh);
    if (clash.isPresent()) {
      return handleExistingForEnqueue(clash.get(), command, now);
    }
    return new JobClaim(reload(fresh.id()), false);
  }

  private JobClaim handleExistingForEnqueue(
      BackgroundJob existing, JobStartCommand command, Instant now) {
    if (!existing.workspaceId().equals(command.workspaceId())
        || !existing.jobType().equals(command.jobType().trim())) {
      throw ApplicationException.conflict(
          "IDEMPOTENCY_KEY_REUSED", "This idempotency key was already used for a different job.");
    }
    if (existing.status() == JobStatus.SUCCEEDED
        || existing.status() == JobStatus.QUEUED
        || existing.status() == JobStatus.RUNNING) {
      return new JobClaim(existing, true);
    }
    if (existing.status() == JobStatus.FAILED) {
      if (!jobRepository.requeueForRun(existing.id(), now)) {
        return new JobClaim(reload(existing.id()), true);
      }
      return new JobClaim(reload(existing.id()), false);
    }
    throw ApplicationException.conflict(
        "JOB_IN_PROGRESS",
        "Job "
            + existing.id()
            + " is "
            + existing.status().name().toLowerCase(Locale.ROOT)
            + " and cannot be queued again.");
  }

  /**
   * Atomically claims a QUEUED or FAILED job for execution by a worker consumer. Returns empty when
   * another worker already claimed or completed the job (making duplicate deliveries safe).
   */
  public Optional<BackgroundJob> claimQueuedOrFailed(UUID jobId) {
    if (jobId == null || !jobRepository.claimForRun(jobId, clock.instant())) {
      return Optional.empty();
    }
    return jobRepository.findById(jobId);
  }

  public BackgroundJob progress(UUID jobId, int progress, String message) {
    Instant now = clock.instant();
    if (!jobRepository.updateProgress(jobId, progress, message, now)) {
      throw ApplicationException.notFound("JOB_NOT_FOUND", "Job not found.");
    }
    return reload(jobId);
  }

  public BackgroundJob complete(UUID jobId, UUID entityId, String message) {
    Instant now = clock.instant();
    if (!jobRepository.succeed(jobId, entityId, message, now)) {
      throw ApplicationException.notFound("JOB_NOT_FOUND", "Job not found.");
    }
    return reload(jobId);
  }

  public BackgroundJob fail(UUID jobId, String errorDetail) {
    Instant now = clock.instant();
    jobRepository.fail(jobId, errorDetail, now);
    return reload(jobId);
  }

  public BackgroundJob get(UUID workspaceId, UUID jobId) {
    return jobRepository
        .findById(jobId)
        .filter(candidate -> candidate.workspaceId().equals(workspaceId))
        .orElseThrow(() -> ApplicationException.notFound("JOB_NOT_FOUND", "Job not found."));
  }

  public PageResult<BackgroundJob> list(
      UUID workspaceId, String status, String jobType, int page, int size) {
    String normalizedStatus = null;
    if (status != null && !status.isBlank()) {
      try {
        normalizedStatus = JobStatus.valueOf(status.trim().toUpperCase(Locale.ROOT)).name();
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation(
            "INVALID_JOB_STATUS",
            "Status must be QUEUED, RUNNING, SUCCEEDED, FAILED or CANCELLED.");
      }
    }
    String normalizedType = jobType == null || jobType.isBlank() ? null : jobType.trim();
    return jobRepository.listByWorkspace(
        workspaceId, normalizedStatus, normalizedType, Math.max(0, page), Math.max(1, size));
  }

  /**
   * Recovers jobs left RUNNING by a crashed process: anything not updated since {@code olderThan}
   * is marked FAILED with {@code failureCode} so the next claim can retry it (FR-AUTO-011).
   */
  public int recoverStaleRunning(Instant olderThan, String failureCode) {
    if (olderThan == null) {
      throw ApplicationException.validation(
          "INVALID_JOB_THRESHOLD", "A stale-job threshold instant is required.");
    }
    String code = failureCode == null || failureCode.isBlank() ? "JOB_ABANDONED" : failureCode;
    return jobRepository.failStaleRunning(olderThan, code, clock.instant());
  }

  /** Points a claimed job at its latest entity (for example a new render attempt on retry). */
  public BackgroundJob reassignEntity(UUID jobId, UUID entityId) {
    if (jobId == null || entityId == null) {
      throw ApplicationException.validation(
          "INVALID_JOB", "Job id and entity id are required to reassign a job.");
    }
    Instant now = clock.instant();
    if (!jobRepository.updateEntityId(jobId, entityId, now)) {
      throw ApplicationException.notFound("JOB_NOT_FOUND", "Job not found.");
    }
    return reload(jobId);
  }

  private BackgroundJob reload(UUID jobId) {
    return jobRepository
        .findById(jobId)
        .orElseThrow(() -> ApplicationException.notFound("JOB_NOT_FOUND", "Job not found."));
  }

  private String namespacedKey(JobStartCommand command) {
    String raw = command.idempotencyKey() == null ? "" : command.idempotencyKey().trim();
    if (raw.isEmpty()) {
      raw = "gen-" + idGenerator.nextId();
    }
    if (raw.length() > 120) {
      throw ApplicationException.validation(
          "INVALID_IDEMPOTENCY_KEY", "Idempotency key must be at most 120 characters.");
    }
    String key = command.jobType().trim() + ":" + command.workspaceId() + ":" + raw;
    if (key.length() > 200) {
      throw ApplicationException.validation(
          "INVALID_IDEMPOTENCY_KEY", "Idempotency key is too long for this job type.");
    }
    return key;
  }
}
