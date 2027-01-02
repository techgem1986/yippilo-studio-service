package com.yippilo.studio.application.automation;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationRun;
import java.util.List;
import java.util.UUID;

/**
 * Automation run history queries and manual triggers (FR-AUTO-001, FR-AUTO-011). A manual trigger
 * records and enqueues the run atomically, so the HTTP request returns
 * the RUNNING run at once and the studio polls {@link #get} for its stage and outcome — a run
 * generates images, narration and a render over minutes, far longer than a proxy waits before it
 * answers 504.
 */
public final class AutomationRunService {

  private static final int MAX_LISTED = 100;

  private final AutomationConfigRepository configRepository;
  private final AutomationRunRepository runRepository;
  private final AutomationSchedulerService schedulerService;

  public AutomationRunService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationSchedulerService schedulerService) {
    this.configRepository = configRepository;
    this.runRepository = runRepository;
    this.schedulerService = schedulerService;
  }

  /** Newest-first run history for a user, optionally narrowed to one series. */
  public List<AutomationRun> list(UUID actorUserId, UUID userId, UUID seriesId) {
    OwnerGuard.requireOwner(userId, actorUserId);
    return runRepository.listByUser(userId, seriesId, MAX_LISTED);
  }

  /** One run of the user — the live status of a run started by {@link #runNow}. */
  public AutomationRun get(UUID actorUserId, UUID userId, UUID runId) {
    OwnerGuard.requireOwner(userId, actorUserId);
    return runRepository
        .findById(runId)
        .filter(run -> run.userId().equals(userId))
        .orElseThrow(() ->
            ApplicationException.notFound("AUTOMATION_RUN_NOT_FOUND", "Automation run not found."));
  }

  /** Requeues an admission failure that occurred before any provider or publishing call. */
  public AutomationRun retry(UUID actorUserId, UUID userId, UUID runId) {
    OwnerGuard.requireOwner(userId, actorUserId);
    get(actorUserId, userId, runId);
    return runRepository.retryAdmissionFailure(runId, userId)
        .orElseThrow(() -> ApplicationException.conflict(
            "AUTOMATION_RETRY_UNAVAILABLE",
            "This run cannot be safely resumed automatically, or its previous worker has not finished."));
  }

  /**
   * Triggers one run now for a configuration whose automation is enabled and not paused. The same
   * approval, budget and authorization boundaries apply as for a scheduled run. The run executes in
   * the background: the returned run is RUNNING and reports its own progress and outcome.
   */
  public AutomationRun runNow(UUID actorUserId, UUID userId, UUID configId) {
    OwnerGuard.requireOwner(userId, actorUserId);
    AutomationConfig config =
        configRepository
            .findById(configId)
            .filter(candidate -> candidate.userId().equals(userId))
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "AUTOMATION_CONFIG_NOT_FOUND", "Automation configuration not found."));
    if (!config.enabled()) {
      throw ApplicationException.conflict(
          "AUTOMATION_DISABLED", "Enable the automation before running it.");
    }
    if (config.paused()) {
      throw ApplicationException.conflict(
          "AUTOMATION_PAUSED", "Resume the automation before running it.");
    }
    return schedulerService.requestRun(config, "MANUAL");
  }
}
