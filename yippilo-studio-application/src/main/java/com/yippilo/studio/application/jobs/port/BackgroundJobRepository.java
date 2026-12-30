package com.yippilo.studio.application.jobs.port;

import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.shared.PageResult;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface BackgroundJobRepository {

  Optional<BackgroundJob> findById(UUID id);

  Optional<BackgroundJob> findByIdempotencyKey(String idempotencyKey);

  /**
   * Inserts the job unless its idempotency key already exists. Returns the existing row when the
   * key is taken (concurrent request race) and empty when the insert succeeded.
   */
  Optional<BackgroundJob> insertIfAbsent(BackgroundJob job);

  /** Atomically moves a QUEUED or FAILED job to RUNNING, incrementing attempts. */
  boolean claimForRun(UUID id, Instant now);

  /** Atomically moves a FAILED job back to QUEUED so a worker consumer can pick it up. */
  boolean requeueForRun(UUID id, Instant now);

  boolean updateProgress(UUID id, int progress, String message, Instant now);

  boolean succeed(UUID id, UUID entityId, String message, Instant now);

  boolean fail(UUID id, String errorDetail, Instant now);

  PageResult<BackgroundJob> listByWorkspace(
      UUID workspaceId, String status, String jobType, int page, int size);

  /**
   * Marks RUNNING jobs that have not been updated since {@code olderThan} as FAILED so they can be
   * reclaimed (recoverable state after a worker/API crash). Returns the number of recovered jobs.
   */
  int failStaleRunning(Instant olderThan, String errorDetail, Instant now);

  /** Updates the job's entity reference (e.g. to the newest render attempt on retry). */
  boolean updateEntityId(UUID id, UUID entityId, Instant now);
}
