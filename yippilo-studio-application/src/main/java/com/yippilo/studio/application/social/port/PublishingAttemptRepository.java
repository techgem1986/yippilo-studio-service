package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.social.PublishingAttempt;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistence port for publishing attempt history (FR-SOC-012/015). */
public interface PublishingAttemptRepository {

  void insert(PublishingAttempt attempt);

  /**
   * Records the outcome of an attempt that was previously inserted as STARTED, keeping the
   * immutable (job, attempt_number) identity intact.
   */
  void complete(
      UUID attemptId, String status, String externalPostId, String detail, Instant finishedAt);

  List<PublishingAttempt> listByJob(UUID jobId);
}
