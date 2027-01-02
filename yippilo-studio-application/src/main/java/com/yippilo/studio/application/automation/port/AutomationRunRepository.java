package com.yippilo.studio.application.automation.port;

import com.yippilo.studio.domain.automation.AutomationRun;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for automation run history (FR-AUTO-011, FR-AUTO-012). */
public interface AutomationRunRepository {

  /** Inserts a run unless the (configuration, scheduled slot) pair already exists. */
  Optional<AutomationRun> insertIfAbsent(AutomationRun run);

  AutomationRun update(AutomationRun run);

  Optional<AutomationRun> findById(UUID id);

  Optional<AutomationRun> findBySlot(UUID configId, Instant scheduledFor);

  /** Records the first selected topic for a run and returns the persisted choice. */
  UUID checkpointTopic(UUID runId, UUID topicId);

  /** Returns the topic checkpoint, if one was recorded. */
  Optional<UUID> findCheckpointTopic(UUID runId);

  /** Atomically requeues a finished run rejected before any workflow side effects. */
  Optional<AutomationRun> retryAdmissionFailure(UUID runId, UUID userId);

  /** Newest-first runs for a user, optionally filtered by series. */
  List<AutomationRun> listByUser(UUID userId, UUID seriesId, int limit);

  List<AutomationRun> listRunning();

  /** Fails runs left RUNNING by a crashed worker (restart recovery). */
  int failStaleRunning(Instant startedBefore, String note, Instant finishedAt);
}
