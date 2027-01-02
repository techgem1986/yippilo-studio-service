package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationDispatchQueue;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.automation.AutomationSchedulerService;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.content.port.ScriptRepository;
import com.yippilo.studio.application.content.port.TopicRepository;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.video.VideoProjectService;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.automation.AutomationApprovalMode;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationFrequency;
import com.yippilo.studio.domain.automation.AutomationRun;
import com.yippilo.studio.domain.automation.AutomationStage;
import com.yippilo.studio.domain.automation.RunOutcome;
import com.yippilo.studio.domain.content.ApprovalMode;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.SeriesBudget;
import com.yippilo.studio.domain.content.SeriesMode;
import com.yippilo.studio.domain.content.SeriesSchedule;
import com.yippilo.studio.domain.content.Script;
import com.yippilo.studio.domain.content.ScriptStatus;
import com.yippilo.studio.domain.content.Topic;
import com.yippilo.studio.domain.content.TopicStatus;
import java.time.Instant;
import java.time.LocalTime;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

@Tag("integration")
@Tag("phase-4")
class AutomationSchedulerPersistenceIT extends AbstractIntegrationTest {

  private static final Instant SLOT = Instant.parse("2027-01-01T09:00:00Z");
  private static final Instant NEXT = SLOT.plusSeconds(86400);

  @Autowired private JdbcClient jdbc;
  @Autowired private ContentSeriesRepository seriesRepository;
  @Autowired private AutomationConfigRepository configRepository;
  @Autowired private AutomationRunRepository runRepository;
  @Autowired private AutomationDispatchQueue queue;
  @Autowired private TransactionRunner transactions;
  @Autowired private ScriptRepository scriptRepository;
  @Autowired private TopicRepository topicRepository;
  @Autowired private VideoProjectService videoProjectService;

  @Test
  void oneTimeConfigurationsAreExcludedFromDueWorkAndCannotBeClaimed() {
    UUID userId = insertUser();
    AutomationConfig once = insertConfig(userId, SeriesMode.ONE_TIME);
    AutomationConfig recurring = insertConfig(userId, SeriesMode.SERIES);

    assertThat(configRepository.listDue(SLOT, 100))
        .extracting(AutomationConfig::id)
        .contains(recurring.id())
        .doesNotContain(once.id());
    assertThat(configRepository.claimSlot(once.id(), SLOT, NEXT, SLOT)).isFalse();
    assertThat(configRepository.claimSlot(recurring.id(), SLOT, NEXT, SLOT)).isTrue();
    assertThat(configRepository.findById(once.id()).orElseThrow().nextRunAt()).isEqualTo(SLOT);
  }

  @Test
  void runInsertFailureRollsBackClaimAndLastRunAndSuccessKeepsTheAdvancedSlot() {
    UUID userId = insertUser();
    AutomationConfig existing = insertConfig(userId, SeriesMode.SERIES);
    AutomationConfig target = insertConfig(userId, SeriesMode.SERIES);
    UUID duplicateRunId = UUID.randomUUID();
    runRepository.insertIfAbsent(run(duplicateRunId, existing)).orElseThrow();

    assertThatThrownBy(() ->
            transactions.inTransaction(() -> {
              assertThat(configRepository.claimSlot(target.id(), SLOT, NEXT, SLOT)).isTrue();
              configRepository.recordLastRun(target.id(), SLOT);
              runRepository.insertIfAbsent(run(duplicateRunId, target));
              return null;
            }))
        .isInstanceOf(DataIntegrityViolationException.class);
    AutomationConfig rolledBack = configRepository.findById(target.id()).orElseThrow();
    assertThat(rolledBack.nextRunAt()).isEqualTo(SLOT);
    assertThat(rolledBack.lastRunAt()).isNull();
    assertThat(runRepository.findBySlot(target.id(), SLOT)).isEmpty();

    transactions.inTransaction(() -> {
      assertThat(configRepository.claimSlot(target.id(), SLOT, NEXT, SLOT)).isTrue();
      runRepository.insertIfAbsent(run(UUID.randomUUID(), target)).orElseThrow();
      configRepository.recordLastRun(target.id(), SLOT);
      return null;
    });
    AutomationConfig advanced = configRepository.findById(target.id()).orElseThrow();
    assertThat(advanced.nextRunAt()).isEqualTo(NEXT);
    assertThat(advanced.lastRunAt()).isEqualTo(SLOT);
    assertThat(runRepository.findBySlot(target.id(), SLOT)).isPresent();
  }

  @Test
  void enqueueFailureRollsBackTheRunAndLastRunTimestamp() {
    UUID userId = insertUser();
    AutomationConfig config = insertConfig(userId, SeriesMode.SERIES);
    UUID runId = UUID.randomUUID();
    AutomationSchedulerService scheduler =
        new AutomationSchedulerService(
            configRepository,
            runRepository,
            id -> {
              queue.dispatch(id);
              throw new IllegalStateException("enqueue failed");
            },
            () -> runId,
            Clock.fixed(SLOT, ZoneOffset.UTC),
            transactions);

    assertThatThrownBy(() -> scheduler.requestRun(config, "MANUAL"))
        .isInstanceOf(IllegalStateException.class);
    assertThat(runRepository.findById(runId)).isEmpty();
    assertThat(configRepository.findById(config.id()).orElseThrow().lastRunAt()).isNull();
    assertThat(queueState(runId)).isEmpty();
  }

  @Test
  void projectAndRunCheckpointRollBackTogether() {
    UUID userId = insertUser();
    AutomationConfig config = insertConfig(userId, SeriesMode.ONE_TIME);
    UUID runId = UUID.randomUUID();
    UUID topicId = UUID.randomUUID();
    UUID scriptId = UUID.randomUUID();
    topicRepository.insertIgnoreDuplicates(
        List.of(new Topic(topicId, userId, config.seriesId(), "Topic", "", 50, TopicStatus.SELECTED, SLOT)));
    scriptRepository.insert(
        new Script(scriptId, userId, config.seriesId(), topicId, "Video",
            "[SCENE 1]\nA story begins.", 1, ScriptStatus.APPROVED, 3, 5, Map.of(), SLOT, SLOT));
    AutomationRun run = runRepository.insertIfAbsent(run(runId, config)).orElseThrow();

    assertThatThrownBy(() -> transactions.inTransaction(() -> {
      VideoProjectService.ProjectDetail project = videoProjectService.createFromScript(
          userId, userId, new VideoProjectService.CreateVideoCommand(scriptId, null));
      runRepository.update(run.withProgress(AutomationStage.VIDEO_PROJECT, scriptId, project.project().id()));
      throw new IllegalStateException("simulate checkpoint failure");
    })).isInstanceOf(IllegalStateException.class);

    assertThat(videoProjectService.list(userId, userId)).isEmpty();
    assertThat(runRepository.findById(runId).orElseThrow().producedVideoId()).isNull();
  }

  @Test
  void topicCheckpointKeepsTheFirstChoice() {
    UUID userId = insertUser();
    AutomationConfig config = insertConfig(userId, SeriesMode.ONE_TIME);
    UUID runId = UUID.randomUUID();
    UUID firstTopic = UUID.randomUUID();
    runRepository.insertIfAbsent(run(runId, config)).orElseThrow();

    assertThat(runRepository.findCheckpointTopic(runId)).isEmpty();
    assertThat(runRepository.checkpointTopic(runId, firstTopic)).isEqualTo(firstTopic);
    assertThat(runRepository.checkpointTopic(runId, UUID.randomUUID())).isEqualTo(firstTopic);
    assertThat(runRepository.findCheckpointTopic(runId)).contains(firstTopic);
  }

  @Test
  void concurrentTopicCheckpointsAgree() throws Exception {
    UUID userId = insertUser();
    AutomationConfig config = insertConfig(userId, SeriesMode.ONE_TIME);
    UUID runId = UUID.randomUUID();
    runRepository.insertIfAbsent(run(runId, config)).orElseThrow();
    UUID firstTopic = UUID.randomUUID();
    UUID secondTopic = UUID.randomUUID();
    CountDownLatch start = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(() -> { start.await(); return runRepository.checkpointTopic(runId, firstTopic); });
      var second = pool.submit(() -> { start.await(); return runRepository.checkpointTopic(runId, secondTopic); });
      start.countDown();
      UUID stored = first.get();
      assertThat(stored).isIn(firstTopic, secondTopic);
      assertThat(second.get()).isEqualTo(stored);
      assertThat(runRepository.findCheckpointTopic(runId)).contains(stored);
    }
  }

  @Test
  void admissionRetryIsOwnerScopedAndQueuedOnceAcrossConcurrentRequests() throws Exception {
    UUID userId = insertUser();
    AutomationConfig config = insertConfig(userId, SeriesMode.ONE_TIME);
    UUID runId = UUID.randomUUID();
    AutomationRun failed = run(runId, config).finish(
        RunOutcome.FAILED, AutomationStage.TOPIC_GENERATION,
        "AUTOMATION_BUDGET_EXHAUSTED: Daily budget is exhausted.", null, null, SLOT);
    runRepository.insertIfAbsent(failed).orElseThrow();
    queue.dispatch(runId);
    jdbc.sql("UPDATE automation_dispatch_queue SET state = 'STARTED' WHERE run_id = ?")
        .param(runId).update();
    assertThat(runRepository.retryAdmissionFailure(runId, userId)).isEmpty();
    queue.markFinished(runId);
    assertThat(runRepository.retryAdmissionFailure(runId, UUID.randomUUID())).isEmpty();

    CountDownLatch start = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(() -> { start.await(); return runRepository.retryAdmissionFailure(runId, userId); });
      var second = pool.submit(() -> { start.await(); return runRepository.retryAdmissionFailure(runId, userId); });
      start.countDown();
      assertThat(List.of(first.get(), second.get()).stream().filter(Optional::isPresent).count()).isEqualTo(1);
    }
    assertThat(queueState(runId)).contains("PENDING");
    assertThat(runRepository.findById(runId).orElseThrow().outcome()).isEqualTo(RunOutcome.RUNNING);
    assertThat(jdbc.sql("SELECT COUNT(*) FROM automation_retry_history WHERE run_id = ?")
        .param(runId).query(Integer.class).single()).isEqualTo(1);
  }

  @Test
  void retryRefusesARecordedTopicOrUncertainFailure() {
    UUID userId = insertUser();
    AutomationConfig config = insertConfig(userId, SeriesMode.ONE_TIME);
    UUID runId = UUID.randomUUID();
    AutomationRun failed = run(runId, config).finish(
        RunOutcome.FAILED, AutomationStage.TOPIC_GENERATION,
        "AUTOMATION_BUDGET_EXHAUSTED: Daily budget is exhausted.", null, null, SLOT);
    runRepository.insertIfAbsent(failed).orElseThrow();
    runRepository.checkpointTopic(runId, UUID.randomUUID());
    queue.dispatch(runId);
    jdbc.sql("UPDATE automation_dispatch_queue SET state = 'STARTED' WHERE run_id = ?")
        .param(runId).update();
    queue.markFinished(runId);
    assertThat(runRepository.retryAdmissionFailure(runId, userId)).isEmpty();
    assertThat(queueState(runId)).contains("FINISHED");
  }

  @Test
  void admissionRetryRejectsExistingRunScopedProviderJobs() {
    UUID userId = insertUser();
    AutomationConfig config = insertConfig(userId, SeriesMode.ONE_TIME);
    UUID runId = UUID.randomUUID();
    AutomationRun failed = run(runId, config).finish(
        RunOutcome.FAILED, AutomationStage.TOPIC_GENERATION,
        "AUTOMATION_BUDGET_EXHAUSTED: Daily budget is exhausted.", null, null, SLOT);
    runRepository.insertIfAbsent(failed).orElseThrow();
    queue.dispatch(runId);
    jdbc.sql("UPDATE automation_dispatch_queue SET state = 'FINISHED' WHERE run_id = ?")
        .param(runId).update();
    jdbc.sql("INSERT INTO background_jobs (id, user_id, job_type, queue, status, progress,"
            + " idempotency_key, attempts, created_at, updated_at)"
            + " VALUES (?, ?, 'TOPIC_GENERATION', 'topic', 'FAILED', 0, ?, 1, now(), now())")
        .params(UUID.randomUUID(), userId, "TOPIC_GENERATION:" + userId + ":auto:" + runId + ":topic")
        .update();

    assertThat(runRepository.retryAdmissionFailure(runId, userId)).isEmpty();
    assertThat(queueState(runId)).contains("FINISHED");
  }

  @Test
  void aCommittedRunIsClaimedAtMostOnceAcrossWorkers() throws Exception {
    UUID userId = insertUser();
    AutomationConfig config = insertConfig(userId, SeriesMode.SERIES);
    UUID runId = UUID.randomUUID();
    AutomationSchedulerService scheduler =
        new AutomationSchedulerService(
            configRepository, runRepository, queue, () -> runId,
            Clock.fixed(SLOT, ZoneOffset.UTC), transactions);
    scheduler.requestRun(config, "MANUAL");
    assertThat(queueState(runId)).contains("PENDING");

    CountDownLatch start = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(() -> { start.await(); return queue.claimNext(); });
      var second = pool.submit(() -> { start.await(); return queue.claimNext(); });
      start.countDown();
      assertThat(List.of(first.get(), second.get()))
          .containsExactlyInAnyOrder(Optional.of(runId), Optional.empty());
    }
    assertThat(queueState(runId)).contains("STARTED");
    assertThat(queue.claimNext()).isEmpty();
    queue.markFinished(runId);
    assertThat(queueState(runId)).contains("FINISHED");
  }

  private Optional<String> queueState(UUID runId) {
    return jdbc.sql("SELECT state FROM automation_dispatch_queue WHERE run_id = ?")
        .param(runId)
        .query(String.class)
        .optional();
  }

  private UUID insertUser() {
    UUID id = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, status)"
                + " VALUES (?, ?, ?, ?, ?)")
        .params(
            id, "scheduler-it-" + id + "@yippilo.local", "not-a-real-hash", "Scheduler", "ACTIVE")
        .update();
    return id;
  }

  private AutomationConfig insertConfig(UUID userId, SeriesMode mode) {
    UUID seriesId = UUID.randomUUID();
    seriesRepository.insert(
        new ContentSeries(
            seriesId,
            userId,
            "Scheduler " + seriesId,
            null,
            "Test",
            "en",
            "Calm",
            "Everyone",
            30,
            AspectRatio.PORTRAIT,
            "Cinematic",
            null,
            List.of(),
            "",
            List.of(),
            true,
            ApprovalMode.FULLY_AUTOMATED,
            SeriesSchedule.defaultSchedule(),
            SeriesBudget.defaultBudget(),
            SLOT,
            SLOT,
            mode));
    return configRepository.insert(
        new AutomationConfig(
            UUID.randomUUID(),
            userId,
            seriesId,
            true,
            false,
            AutomationFrequency.DAILY,
            LocalTime.of(9, 0),
            List.of(),
            "UTC",
            List.of(),
            List.of(),
            true,
            AutomationApprovalMode.AUTOMATIC,
            AutomationApprovalMode.AUTOMATIC,
            AutomationApprovalMode.AUTOMATIC,
            Map.of(),
            SLOT,
            null,
            null,
            userId,
            SLOT,
            SLOT));
  }

  private static AutomationRun run(UUID id, AutomationConfig config) {
    return new AutomationRun(
        id,
        config.userId(),
        config.id(),
        config.seriesId(),
        SLOT,
        SLOT,
        "SCHEDULE",
        RunOutcome.RUNNING,
        AutomationStage.TOPIC_GENERATION,
        null,
        null,
        null,
        null);
  }
}
