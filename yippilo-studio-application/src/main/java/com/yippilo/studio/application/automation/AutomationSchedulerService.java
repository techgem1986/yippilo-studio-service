package com.yippilo.studio.application.automation;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationSchedule;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Due-work scanner for series automation (FR-AUTO-002/003/004, FR-AUTO-010). Each tick claims the
 * current slot of every due configuration atomically (advancing {@code next_run_at} only if it is
 * still the slot that was read), inserts one run per (configuration, slot) and executes it. Missed
 * slots are skipped instead of backfilled, so a paused environment never produces a burst of runs,
 * and a duplicate tick or a second worker instance cannot create a second run for the same slot.
 */
public final class AutomationSchedulerService {

  /** Summary of one scheduler tick. */
  public record TickResult(int claimed, int succeeded, int failed) {}

  private static final int MAX_CONFIGS_PER_TICK = 20;

  private final AutomationConfigRepository configRepository;
  private final AutomationRunRepository runRepository;
  private final AutomationWorkflowService workflowService;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public AutomationSchedulerService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationWorkflowService workflowService,
      IdGenerator idGenerator,
      Clock clock) {
    this.configRepository = configRepository;
    this.runRepository = runRepository;
    this.workflowService = workflowService;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  /** Claims and executes every due configuration slot. */
  public TickResult tick() {
    Instant now = clock.instant();
    int claimed = 0;
    int succeeded = 0;
    int failed = 0;
    for (AutomationConfig config : configRepository.listDue(now, MAX_CONFIGS_PER_TICK)) {
      Instant slot = config.nextRunAt();
      Instant next = nextSlotAfter(config, slot, now);
      if (!configRepository.claimSlot(config.id(), slot, next, now)) {
        continue;
      }
      AutomationRun run =
          new AutomationRun(
              idGenerator.nextId(),
              config.workspaceId(),
              config.id(),
              config.seriesId(),
              slot,
              now,
              "SCHEDULE",
              RunOutcome.RUNNING,
              AutomationStage.TOPIC_GENERATION,
              null,
              null,
              null,
              null);
      if (runRepository.insertIfAbsent(run).isEmpty()) {
        continue;
      }
      claimed++;
      configRepository.update(config.withLastRun(now, now));
      AutomationRun finished = workflowService.executeRun(run.id());
      if (finished.outcome() == RunOutcome.FAILED) {
        failed++;
      } else {
        succeeded++;
      }
    }
    return new TickResult(claimed, succeeded, failed);
  }

  /** Fails runs left RUNNING by a crashed worker so the history stays truthful after restart. */
  public int recoverStaleRuns(Duration staleAfter) {
    Instant now = clock.instant();
    return runRepository.failStaleRunning(
        now.minus(staleAfter),
        "AUTOMATION_RUN_ABANDONED: the worker stopped before the run finished.",
        now);
  }

  /**
   * Next slot after {@code now} (missed slots are skipped). Falls back to computing from the slot
   * when the clock has not moved past the following slot.
   */
  private static Instant nextSlotAfter(AutomationConfig config, Instant slot, Instant now) {
    Instant fromSlot = AutomationSchedule.nextRunAfter(config, slot);
    return fromSlot.isAfter(now) ? fromSlot : AutomationSchedule.nextRunAfter(config, now);
  }

  /** Convenience for the API: trigger one run for a configuration immediately (manual trigger). */
  public AutomationRun runNow(AutomationConfig config, String trigger) {
    Instant now = clock.instant();
    UUID runId = idGenerator.nextId();
    AutomationRun run =
        new AutomationRun(
            runId,
            config.workspaceId(),
            config.id(),
            config.seriesId(),
            now,
            now,
            trigger == null || trigger.isBlank() ? "MANUAL" : trigger.trim().toUpperCase(),
            RunOutcome.RUNNING,
            AutomationStage.TOPIC_GENERATION,
            null,
            null,
            null,
            null);
    AutomationRun stored =
        runRepository
            .insertIfAbsent(run)
            .orElseThrow(() ->
                new IllegalStateException(
                    "A run for this automation slot already exists; retry in a moment."));
    configRepository.update(config.withLastRun(now, now));
    return workflowService.executeRun(stored.id());
  }
}
