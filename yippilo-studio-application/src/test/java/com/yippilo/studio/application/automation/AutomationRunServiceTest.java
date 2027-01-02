package com.yippilo.studio.application.automation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunDispatcher;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.shared.ApplicationException;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A manual trigger ("Generate & publish now") records the run and returns it at once: the workflow
 * runs in the background, because a run takes minutes and a request held open that long is what a
 * proxy answers 504 to.
 */
class AutomationRunServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID SERIES_ID = UUID.randomUUID();
  private static final UUID CONFIG_ID = UUID.randomUUID();
  private static final UUID RUN_ID = UUID.randomUUID();

  private AutomationConfigRepository configRepository;
  private AutomationRunRepository runRepository;
  private AutomationRunService service;
  private final AtomicReference<UUID> dispatched = new AtomicReference<>();

  @BeforeEach
  void setUp() {
    configRepository = mock(AutomationConfigRepository.class);
    runRepository = mock(AutomationRunRepository.class);
    IdGenerator idGenerator = mock(IdGenerator.class);
    when(idGenerator.nextId()).thenReturn(RUN_ID);
    when(runRepository.insertIfAbsent(any()))
        .thenAnswer(invocation -> Optional.of(invocation.getArgument(0)));
    when(runRepository.update(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(configRepository.update(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(configRepository.findById(CONFIG_ID)).thenReturn(Optional.of(config()));

    AutomationSchedulerService schedulerService =
        new AutomationSchedulerService(
            configRepository,
            runRepository,
            dispatched::set,
            idGenerator,
            Clock.fixed(NOW, ZoneOffset.UTC),
            directTransactions());
    service = new AutomationRunService(configRepository, runRepository, schedulerService);
  }

  @Test
  void runNowRecordsTheRunAndHandsItToTheBackgroundDispatcher() {
    AutomationRun run = service.runNow(USER_ID, USER_ID, CONFIG_ID);

    assertThat(run.id()).isEqualTo(RUN_ID);
    assertThat(run.outcome()).isEqualTo(RunOutcome.RUNNING);
    assertThat(run.stage()).isEqualTo(AutomationStage.TOPIC_GENERATION);
    assertThat(run.trigger()).isEqualTo("MANUAL");
    assertThat(run.finishedAt()).isNull();
    assertThat(dispatched.get()).isEqualTo(RUN_ID);
    // The request returns while the run is still in flight: nothing marks it finished here.
    verify(runRepository, never()).update(any());
  }

  @Test
  void aRunThatCannotBeEnqueuedPropagatesTheFailure() {
    AutomationRunDispatcher refusing =
        runId -> {
          throw new IllegalStateException("The automation queue is unavailable.");
        };
    AutomationSchedulerService schedulerService =
        new AutomationSchedulerService(
            configRepository,
            runRepository,
            refusing,
            () -> RUN_ID,
            Clock.fixed(NOW, ZoneOffset.UTC),
            directTransactions());
    AutomationRunService refusingService =
        new AutomationRunService(configRepository, runRepository, schedulerService);

    assertThatThrownBy(() -> refusingService.runNow(USER_ID, USER_ID, CONFIG_ID))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("queue is unavailable");
    verify(runRepository, never()).update(any());
  }

  @Test
  void retryRequiresOwnershipAndPropagatesUnsafeRetryConflict() {
    when(runRepository.findById(RUN_ID)).thenReturn(Optional.of(runOwnedBy(UUID.randomUUID())));
    assertThatThrownBy(() -> service.retry(USER_ID, USER_ID, RUN_ID))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("AUTOMATION_RUN_NOT_FOUND"));
    verify(runRepository, never()).retryAdmissionFailure(any(), any());

    when(runRepository.findById(RUN_ID)).thenReturn(Optional.of(runOwnedBy(USER_ID)));
    when(runRepository.retryAdmissionFailure(RUN_ID, USER_ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.retry(USER_ID, USER_ID, RUN_ID))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("AUTOMATION_RETRY_UNAVAILABLE"));
  }

  @Test
  void aRunIsOnlyVisibleToItsOwner() {
    when(runRepository.findById(RUN_ID)).thenReturn(Optional.of(runOwnedBy(USER_ID)));
    assertThat(service.get(USER_ID, USER_ID, RUN_ID).stage()).isEqualTo(AutomationStage.RENDERING);

    // An actor acting for another account is refused outright.
    assertThatThrownBy(() -> service.get(USER_ID, UUID.randomUUID(), RUN_ID))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("ACCESS_DENIED"));

    // A run of another account is reported as missing, never handed over.
    when(runRepository.findById(RUN_ID)).thenReturn(Optional.of(runOwnedBy(UUID.randomUUID())));
    assertThatThrownBy(() -> service.get(USER_ID, USER_ID, RUN_ID))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("AUTOMATION_RUN_NOT_FOUND"));

    when(runRepository.findById(RUN_ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.get(USER_ID, USER_ID, RUN_ID))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("AUTOMATION_RUN_NOT_FOUND"));
  }

  private static TransactionRunner directTransactions() {
    return new TransactionRunner() {
      @Override
      public <T> T inTransaction(Supplier<T> work) {
        return work.get();
      }
    };
  }

  private static AutomationRun runOwnedBy(UUID userId) {
    return new AutomationRun(
        RUN_ID,
        userId,
        CONFIG_ID,
        SERIES_ID,
        NOW,
        NOW,
        "MANUAL",
        RunOutcome.RUNNING,
        AutomationStage.RENDERING,
        null,
        null,
        null,
        null);
  }

  private static AutomationConfig config() {
    return new AutomationConfig(
        CONFIG_ID,
        USER_ID,
        SERIES_ID,
        true,
        false,
        AutomationFrequency.DAILY,
        LocalTime.of(12, 0),
        List.of(),
        "UTC",
        List.of(),
        List.of(),
        true,
        AutomationApprovalMode.AUTOMATIC,
        AutomationApprovalMode.AUTOMATIC,
        AutomationApprovalMode.AUTOMATIC,
        Map.of(),
        NOW,
        null,
        null,
        USER_ID,
        NOW,
        NOW);
  }
}
