package com.yippilo.studio.application.automation.port;

import java.util.UUID;

/**
 * Records a stored automation run for asynchronous execution in the caller's database transaction.
 */
public interface AutomationRunDispatcher {

  /**
   * Enqueues the run. Failure must roll back the transaction that created the run.
   */
  void dispatch(UUID runId);
}
