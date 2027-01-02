package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.PublishingStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for publishing jobs (FR-SOC-012..015, FR-AUTO-010). */
public interface PublishingJobRepository {

  void insert(PublishingJob job);

  void update(PublishingJob job);

  Optional<PublishingJob> findById(UUID id);

  Optional<PublishingJob> findByIdForUpdate(UUID id);

  /** Persisted upload boundary; null means the outcome of an older attempt is unknown. */
  Optional<String> uploadOutcome(UUID id);

  void updateUploadOutcome(UUID id, String outcome);

  Optional<PublishingJob> findByIdempotencyKey(String idempotencyKey);

  /** Active duplicate guard: an in-flight/scheduled job for the same project+account. */
  Optional<PublishingJob> findActiveForProjectAndAccount(UUID projectId, UUID accountId);

  PageResult<PublishingJob> listByUser(UUID userId, String status, int page, int size);

  List<PublishingJob> listDue(Instant now);

  List<PublishingJob> listByAccount(UUID accountId);

  /** Number of one user's jobs in a given status (dashboard counters). */
  int countByUserAndStatus(UUID userId, PublishingStatus status);

  /** Distinct owners of jobs in a given status (engagement sync + reconciliation sweeps). */
  List<UUID> distinctUserIdsByStatus(PublishingStatus status);

  int maxAttemptNumber(UUID jobId);
}
