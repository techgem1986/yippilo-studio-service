package com.yippilo.studio.adapters.automation;

import com.yippilo.studio.application.automation.port.AutomationDispatchQueue;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAutomationDispatchQueue implements AutomationDispatchQueue {

  private final JdbcClient jdbc;

  public JdbcAutomationDispatchQueue(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void dispatch(UUID runId) {
    jdbc.sql("INSERT INTO automation_dispatch_queue (run_id, state) VALUES (?, 'PENDING')")
        .param(runId)
        .update();
  }

  @Override
  public Optional<UUID> claimNext() {
    return jdbc.sql(
            "UPDATE automation_dispatch_queue SET state = 'STARTED', started_at = CURRENT_TIMESTAMP"
                + " WHERE run_id = (SELECT run_id FROM automation_dispatch_queue"
                + " WHERE state = 'PENDING' ORDER BY created_at, run_id"
                + " FOR UPDATE SKIP LOCKED LIMIT 1) RETURNING run_id")
        .query(UUID.class)
        .optional();
  }

  @Override
  public void markFinished(UUID runId) {
    int updated =
        jdbc.sql(
                "UPDATE automation_dispatch_queue SET state = 'FINISHED',"
                    + " finished_at = CURRENT_TIMESTAMP WHERE run_id = ? AND state = 'STARTED'")
            .param(runId)
            .update();
    if (updated != 1) {
      throw new IllegalStateException("Automation dispatch was not in the started state: " + runId);
    }
  }
}
