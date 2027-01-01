package com.yippilo.studio.application.automation.port;

import com.yippilo.studio.domain.automation.AutomationConfig;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for per-series automation configurations (FR-AUTO-001..008). */
public interface AutomationConfigRepository {

  List<AutomationConfig> listByUser(UUID userId);

  Optional<AutomationConfig> findById(UUID id);

  Optional<AutomationConfig> findBySeries(UUID seriesId);

  /** Row-locking read used by the scheduler claim and pause/resume transitions. */
  Optional<AutomationConfig> findByIdForUpdate(UUID id);

  AutomationConfig insert(AutomationConfig config);

  AutomationConfig update(AutomationConfig config);

  void delete(UUID id);

  /** Enabled, unpaused configurations whose slot is due at {@code now}, oldest slot first. */
  List<AutomationConfig> listDue(Instant now, int limit);

  /**
   * Claims a due slot: advances {@code next_run_at} only while it still equals {@code
   * expectedNextRun}, so two scheduler instances cannot claim the same slot.
   */
  boolean claimSlot(UUID configId, Instant expectedNextRun, Instant newNextRun, Instant now);

  /** Records a run without overwriting concurrent schedule or pause changes. */
  void recordLastRun(UUID configId, Instant now);
}
