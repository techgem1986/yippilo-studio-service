package com.yippilo.studio.application.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.jobs.port.BackgroundJobRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.jobs.JobStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class JobServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");
  private static final UUID WORKSPACE_ID = new UUID(0, 1);
  private static final UUID ACTOR_ID = new UUID(0, 2);

  private BackgroundJobRepository repository;
  private JobService service;
  private final AtomicInteger ids = new AtomicInteger();

  @BeforeEach
  void setUp() {
    repository = mock(BackgroundJobRepository.class);
    service =
        new JobService(
            repository,
            () -> new UUID(0, 100 + ids.incrementAndGet()),
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private JobService.JobStartCommand command(String key) {
    return new JobService.JobStartCommand(
        WORKSPACE_ID, ACTOR_ID, "TOPIC_GENERATION", "topic-generation", null, key);
  }

  private BackgroundJob job(JobStatus status, int attempts) {
    return new BackgroundJob(
        new UUID(0, 555),
        WORKSPACE_ID,
        "TOPIC_GENERATION",
        "topic-generation",
        status,
        10,
        null,
        "TOPIC_GENERATION:" + WORKSPACE_ID + ":key-1",
        null,
        null,
        attempts,
        NOW,
        NOW);
  }

  @Test
  void claimInsertsNamespacedJobAndMovesItToRunning() {
    when(repository.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(repository.insertIfAbsent(any())).thenReturn(Optional.empty());
    when(repository.claimForRun(any(), any())).thenReturn(true);
    BackgroundJob running =
        new BackgroundJob(
            new UUID(0, 101),
            WORKSPACE_ID,
            "TOPIC_GENERATION",
            "topic-generation",
            JobStatus.RUNNING,
            10,
            null,
            "TOPIC_GENERATION:" + WORKSPACE_ID + ":key-1",
            null,
            null,
            1,
            NOW,
            NOW);
    when(repository.findById(new UUID(0, 101))).thenReturn(Optional.of(running));

    JobService.JobClaim claim = service.claim(command("key-1"));

    assertThat(claim.replayed()).isFalse();
    assertThat(claim.job().status()).isEqualTo(JobStatus.RUNNING);
    assertThat(claim.job().attempts()).isEqualTo(1);
    ArgumentCaptor<BackgroundJob> inserted = ArgumentCaptor.forClass(BackgroundJob.class);
    verify(repository).insertIfAbsent(inserted.capture());
    assertThat(inserted.getValue().idempotencyKey())
        .isEqualTo("TOPIC_GENERATION:" + WORKSPACE_ID + ":key-1");
    assertThat(inserted.getValue().status()).isEqualTo(JobStatus.QUEUED);
  }

  @Test
  void claimReplaysSucceededJobsWithoutClaimingAgain() {
    BackgroundJob succeeded = job(JobStatus.SUCCEEDED, 1);
    when(repository.findByIdempotencyKey(anyString())).thenReturn(Optional.of(succeeded));

    JobService.JobClaim claim = service.claim(command("key-1"));

    assertThat(claim.replayed()).isTrue();
    assertThat(claim.job().status()).isEqualTo(JobStatus.SUCCEEDED);
    verify(repository, never()).insertIfAbsent(any());
    verify(repository, never()).claimForRun(any(), any());
  }

  @Test
  void claimRetriesFailedJobsAndIncrementsAttempts() {
    BackgroundJob failed = job(JobStatus.FAILED, 1);
    BackgroundJob retried = job(JobStatus.RUNNING, 2);
    when(repository.findByIdempotencyKey(anyString())).thenReturn(Optional.of(failed));
    when(repository.claimForRun(failed.id(), NOW)).thenReturn(true);
    when(repository.findById(failed.id())).thenReturn(Optional.of(retried));

    JobService.JobClaim claim = service.claim(command("key-1"));

    assertThat(claim.replayed()).isFalse();
    assertThat(claim.job().attempts()).isEqualTo(2);
    assertThat(claim.job().status()).isEqualTo(JobStatus.RUNNING);
  }

  @Test
  void claimRejectsInProgressJobsAndReusedKeys() {
    when(repository.findByIdempotencyKey(anyString()))
        .thenReturn(Optional.of(job(JobStatus.RUNNING, 1)));
    assertThatThrownBy(() -> service.claim(command("key-1")))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("JOB_IN_PROGRESS");

    BackgroundJob otherType =
        new BackgroundJob(
            new UUID(0, 556),
            WORKSPACE_ID,
            "SCRIPT_GENERATION",
            "script-generation",
            JobStatus.SUCCEEDED,
            100,
            null,
            "x",
            null,
            null,
            1,
            NOW,
            NOW);
    when(repository.findByIdempotencyKey(anyString())).thenReturn(Optional.of(otherType));
    assertThatThrownBy(() -> service.claim(command("key-1")))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("IDEMPOTENCY_KEY_REUSED");
  }

  @Test
  void claimRejectsOverlongKeys() {
    assertThatThrownBy(() -> service.claim(command("x".repeat(121))))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("INVALID_IDEMPOTENCY_KEY");
  }

  @Test
  void enqueueInsertsQueuedJobWithoutRunningAndReplaysInProgress() {
    when(repository.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    when(repository.insertIfAbsent(any())).thenReturn(Optional.empty());
    BackgroundJob queued =
        new BackgroundJob(
            new UUID(0, 101),
            WORKSPACE_ID,
            "TOPIC_GENERATION",
            "yippilo.topic.jobs",
            JobStatus.QUEUED,
            0,
            null,
            "TOPIC_GENERATION:" + WORKSPACE_ID + ":key-q",
            null,
            null,
            0,
            NOW,
            NOW);
    when(repository.findById(new UUID(0, 101))).thenReturn(Optional.of(queued));

    JobService.JobClaim first = service.enqueue(command("key-q"));
    assertThat(first.replayed()).isFalse();
    assertThat(first.job().status()).isEqualTo(JobStatus.QUEUED);
    verify(repository, never()).claimForRun(any(), any());

    when(repository.findByIdempotencyKey(anyString())).thenReturn(Optional.of(queued));
    JobService.JobClaim replay = service.enqueue(command("key-q"));
    assertThat(replay.replayed()).isTrue();
    assertThat(replay.job().id()).isEqualTo(queued.id());
  }

  @Test
  void enqueueRequeuesFailedJobsAndClaimQueuedOrFailedTransitionsToRunning() {
    BackgroundJob failed = job(JobStatus.FAILED, 1);
    BackgroundJob requeued = job(JobStatus.QUEUED, 1);
    when(repository.findByIdempotencyKey(anyString())).thenReturn(Optional.of(failed));
    when(repository.requeueForRun(failed.id(), NOW)).thenReturn(true);
    when(repository.findById(failed.id())).thenReturn(Optional.of(requeued));

    JobService.JobClaim retry = service.enqueue(command("key-1"));
    assertThat(retry.replayed()).isFalse();
    assertThat(retry.job().status()).isEqualTo(JobStatus.QUEUED);

    BackgroundJob running = job(JobStatus.RUNNING, 2);
    when(repository.claimForRun(failed.id(), NOW)).thenReturn(true);
    when(repository.findById(failed.id())).thenReturn(Optional.of(running));
    assertThat(service.claimQueuedOrFailed(failed.id())).contains(running);

    when(repository.claimForRun(failed.id(), NOW)).thenReturn(false);
    assertThat(service.claimQueuedOrFailed(failed.id())).isEmpty();
  }

  @Test
  void recoverStaleRunningDelegatesWithThresholdAndCode() {
    when(repository.failStaleRunning(any(), anyString(), any())).thenReturn(2);

    int recovered = service.recoverStaleRunning(NOW.minusSeconds(3600), null);

    assertThat(recovered).isEqualTo(2);
    verify(repository).failStaleRunning(NOW.minusSeconds(3600), "JOB_ABANDONED", NOW);
    assertThatThrownBy(() -> service.recoverStaleRunning(null, "JOB_ABANDONED"))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("INVALID_JOB_THRESHOLD");
  }
}
