package com.yippilo.studio.application.automation;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunDispatcher;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationSchedule;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Due-work scanner for series automation (FR-AUTO-002/003/004, FR-AUTO-010). Each tick claims the
 * current slot of every due configuration atomically (advancing {@code next_run_at} only if it is
 * still the slot that was read), inserts and enqueues one run per (configuration, slot). Missed
 * slots are skipped instead of backfilled, so a paused environment never produces a burst of runs,
 * and a duplicate tick or a second worker instance cannot create a second run for the same slot.
 */
public final class AutomationSchedulerService {

  /** Summary of one scheduler tick. */
  public record TickResult(int claimed) {}

  private static final int MAX_CONFIGS_PER_TICK = 20;

  private final AutomationConfigRepository configRepository;
  private final AutomationRunRepository runRepository;
  private final AutomationRunDispatcher dispatcher;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final TransactionRunner transactions;

  public AutomationSchedulerService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationRunDispatcher dispatcher,
      IdGenerator idGenerator,
      Clock clock,
      TransactionRunner transactions) {
    this.configRepository = configRepository;
    this.runRepository = runRepository;
    this.dispatcher = dispatcher;
    this.idGenerator = idGenerator;
    this.clock = clock;
    this.transactions = transactions;
  }

  /** Claims and enqueues every due configuration slot. */
  public TickResult tick() {
    Instant now = clock.instant();
    int claimed = 0;
    for (AutomationConfig config : configRepository.listDue(now, MAX_CONFIGS_PER_TICK)) {
      Instant slot = config.nextRunAt();
      Instant next = nextSlotAfter(config, slot, now);
      Optional<AutomationRun> claimedRun =
          transactions.inTransaction(() -> {
            if (!configRepository.claimSlot(config.id(), slot, next, now)) {
              return Optional.empty();
            }
            AutomationRun candidate =
                new AutomationRun(
                    idGenerator.nextId(),
                    config.userId(),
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
            Optional<AutomationRun> stored = runRepository.insertIfAbsent(candidate);
            if (stored.isPresent()) {
              dispatcher.dispatch(stored.get().id());
              configRepository.recordLastRun(config.id(), now);
            }
            return stored;
          });
      if (claimedRun.isEmpty()) {
        continue;
      }
      claimed++;
    }
    return new TickResult(claimed);
  }

  /**
   * Next slot after {@code now} (missed slots are skipped). Falls back to computing from the slot
   * when the clock has not moved past the following slot.
   */
  private static Instant nextSlotAfter(AutomationConfig config, Instant slot, Instant now) {
    Instant fromSlot = AutomationSchedule.nextRunAfter(config, slot);
    return fromSlot.isAfter(now) ? fromSlot : AutomationSchedule.nextRunAfter(config, now);
  }

  /** Convenience for the API: record one run for a configuration immediately (manual trigger). */
  public AutomationRun requestRun(AutomationConfig config, String trigger) {
    Instant now = clock.instant();
    UUID runId = idGenerator.nextId();
    AutomationRun run =
        new AutomationRun(
            runId,
            config.userId(),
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
    return transactions.inTransaction(() -> {
      AutomationRun stored =
          runRepository
              .insertIfAbsent(run)
              .orElseThrow(() ->
                  new IllegalStateException(
                      "A run for this automation slot already exists; retry in a moment."));
      dispatcher.dispatch(stored.id());
      configRepository.recordLastRun(config.id(), now);
      return stored;
    });
  }
}
