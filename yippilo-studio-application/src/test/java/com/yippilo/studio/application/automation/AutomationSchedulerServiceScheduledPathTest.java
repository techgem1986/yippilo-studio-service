package com.yippilo.studio.application.automation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunDispatcher;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.automation.AutomationApprovalMode;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationFrequency;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * The scheduled entry point has to use the same durable queue as "Publish now", and a
 * slot that cannot be claimed or already has a run must not produce a second run (REQ-VQ-01).
 */
class AutomationSchedulerServiceScheduledPathTest {

  private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");
  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID SERIES_ID = UUID.randomUUID();
  private static final UUID CONFIG_ID = UUID.randomUUID();
  private static final UUID RUN_ID = UUID.randomUUID();

  private static AutomationConfig config() {
    return new AutomationConfig(
        CONFIG_ID,
        USER_ID,
        SERIES_ID,
        true,
        false,
        AutomationFrequency.DAILY,
        LocalTime.of(11, 0),
        List.of(),
        "UTC",
        List.of(),
        List.of(),
        true,
        AutomationApprovalMode.AUTOMATIC,
        AutomationApprovalMode.AUTOMATIC,
        AutomationApprovalMode.AUTOMATIC,
        Map.of(),
        NOW.minusSeconds(60),
        NOW.minusSeconds(3600),
        null,
        USER_ID,
        NOW.minusSeconds(7200),
        NOW.minusSeconds(3600));
  }

  private static AutomationRun run() {
    return new AutomationRun(
        RUN_ID,
        USER_ID,
        CONFIG_ID,
        SERIES_ID,
        NOW.minusSeconds(3600),
        NOW,
        "SCHEDULE",
        RunOutcome.RUNNING,
        AutomationStage.TOPIC_GENERATION,
        null,
        null,
        null,
        null);
  }

  private static AutomationSchedulerService service(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationRunDispatcher dispatcher) {
    IdGenerator idGenerator = mock(IdGenerator.class);
    when(idGenerator.nextId()).thenReturn(RUN_ID);
    return new AutomationSchedulerService(
        configRepository,
        runRepository,
        dispatcher,
        idGenerator,
        Clock.fixed(NOW, ZoneOffset.UTC),
        new TransactionRunner() {
          @Override
          public <T> T inTransaction(Supplier<T> work) {
            return work.get();
          }
        });
  }

  @Test
  void aDueSlotIsClaimedAndEnqueued() {
    AutomationConfigRepository configRepository = mock(AutomationConfigRepository.class);
    AutomationRunRepository runRepository = mock(AutomationRunRepository.class);
    AutomationRunDispatcher dispatcher = mock(AutomationRunDispatcher.class);
    when(configRepository.listDue(NOW, 20)).thenReturn(List.of(config()));
    when(configRepository.claimSlot(eq(CONFIG_ID), any(), any(), eq(NOW))).thenReturn(true);
    when(runRepository.insertIfAbsent(any())).thenReturn(Optional.of(run()));

    AutomationSchedulerService.TickResult result =
        service(configRepository, runRepository, dispatcher).tick();

    assertThat(result.claimed()).isEqualTo(1);
    verify(dispatcher, times(1)).dispatch(RUN_ID);
    verify(configRepository).recordLastRun(CONFIG_ID, NOW);
    verify(configRepository, never()).update(any());
  }

  @Test
  void aSlotAnotherWorkerClaimedProducesNoRunAndNoWorkflowCall() {
    AutomationConfigRepository configRepository = mock(AutomationConfigRepository.class);
    AutomationRunRepository runRepository = mock(AutomationRunRepository.class);
    AutomationRunDispatcher dispatcher = mock(AutomationRunDispatcher.class);
    when(configRepository.listDue(NOW, 20)).thenReturn(List.of(config()));
    when(configRepository.claimSlot(eq(CONFIG_ID), any(), any(), eq(NOW))).thenReturn(false);

    AutomationSchedulerService.TickResult result =
        service(configRepository, runRepository, dispatcher).tick();

    assertThat(result.claimed()).isZero();
    verify(runRepository, never()).insertIfAbsent(any());
    verify(dispatcher, never()).dispatch(any());
  }

  @Test
  void aSlotThatAlreadyHasARunProducesNoSecondRun() {
    AutomationConfigRepository configRepository = mock(AutomationConfigRepository.class);
    AutomationRunRepository runRepository = mock(AutomationRunRepository.class);
    AutomationRunDispatcher dispatcher = mock(AutomationRunDispatcher.class);
    when(configRepository.listDue(NOW, 20)).thenReturn(List.of(config()));
    when(configRepository.claimSlot(eq(CONFIG_ID), any(), any(), eq(NOW))).thenReturn(true);
    when(runRepository.insertIfAbsent(any())).thenReturn(Optional.empty());

    AutomationSchedulerService.TickResult result =
        service(configRepository, runRepository, dispatcher).tick();

    assertThat(result.claimed()).isZero();
    verify(configRepository, never()).recordLastRun(any(), any());
    verify(dispatcher, never()).dispatch(any());
  }

  @Test
  void aManualTriggerRecordsOneRunAndNeverExecutesTheWorkflowInline() {
    AutomationConfigRepository configRepository = mock(AutomationConfigRepository.class);
    AutomationRunRepository runRepository = mock(AutomationRunRepository.class);
    AutomationRunDispatcher dispatcher = mock(AutomationRunDispatcher.class);
    when(runRepository.insertIfAbsent(any()))
        .thenAnswer(invocation -> Optional.of(invocation.getArgument(0)));

    AutomationRun recorded =
        service(configRepository, runRepository, dispatcher).requestRun(config(), "MANUAL");

    assertThat(recorded.trigger()).isEqualTo("MANUAL");
    assertThat(recorded.outcome()).isEqualTo(RunOutcome.RUNNING);
    verify(dispatcher).dispatch(RUN_ID);
    verify(runRepository, times(1)).insertIfAbsent(any());
  }
}
