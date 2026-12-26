package com.yippilo.studio.domain.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BackgroundJobTest {

  private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

  private BackgroundJob job() {
    return new BackgroundJob(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "TOPIC_GENERATION",
        "topic-generation",
        JobStatus.RUNNING,
        10,
        null,
        "key",
        null,
        null,
        1,
        NOW,
        NOW);
  }

  @Test
  void transitionHelpersRecordLifecycleFields() {
    BackgroundJob running = job();
    BackgroundJob succeeded = running.succeeded(UUID.randomUUID(), "3 topics generated", NOW);

    assertThat(succeeded.status()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(succeeded.progress()).isEqualTo(100);
    assertThat(succeeded.entityId()).isNotNull();
    assertThat(succeeded.message()).isEqualTo("3 topics generated");
    assertThat(succeeded.errorDetail()).isNull();

    BackgroundJob failed = running.failed("BUDGET_EXHAUSTED", NOW);
    assertThat(failed.status()).isEqualTo(JobStatus.FAILED);
    assertThat(failed.errorDetail()).isEqualTo("BUDGET_EXHAUSTED");

    BackgroundJob progressed = running.withProgress(50, "halfway", NOW);
    assertThat(progressed.progress()).isEqualTo(50);
    assertThat(progressed.message()).isEqualTo("halfway");
  }

  @Test
  void validatesProgressAttemptsAndErrorLength() {
    assertThatThrownBy(() ->
            new BackgroundJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "TYPE",
                "queue",
                JobStatus.QUEUED,
                101,
                null,
                null,
                null,
                null,
                0,
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new BackgroundJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "TYPE",
                "queue",
                JobStatus.QUEUED,
                0,
                null,
                null,
                null,
                null,
                -1,
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class);

    String longError = "x".repeat(1500);
    assertThat(job().failed(longError, NOW).errorDetail()).hasSize(1000);
  }
}
