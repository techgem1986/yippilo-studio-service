package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.video.VideoRenderService;
import com.yippilo.studio.boot.config.VideoConfiguration;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.jobs.JobStatus;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

@Tag("integration")
class JobStartupRecoveryIT extends AbstractIntegrationTest {

  @Autowired private JdbcClient jdbc;
  @Autowired private JobService jobs;
  @Autowired private ApplicationContext context;
  @Autowired private VideoConfiguration videoConfiguration;
  @Autowired private VideoRenderService renders;

  @Test
  void startupReconciliationDoesNotFailAnOldRunningJob() throws Exception {
    UUID userId = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, status)"
                + " VALUES (?, ?, ?, ?, ?)")
        .params(userId, "running-job-" + userId + "@yippilo.local", "test-hash", "Test", "ACTIVE")
        .update();
    var job =
        jobs.claim(
                new JobService.JobStartCommand(
                    userId, userId, "TOPIC_GENERATION", "topic", null, "old-running"))
            .job();
    jdbc.sql("UPDATE background_jobs SET updated_at = '2020-01-01T00:00:00Z' WHERE id = ?")
        .param(job.id())
        .update();

    assertThat(context.containsBean("staleJobRecoveryRunner")).isFalse();
    videoConfiguration.renderReconciliationRunner(renders).run(null);
    assertThat(jobs.get(userId, job.id()).status()).isEqualTo(JobStatus.RUNNING);
  }
}
