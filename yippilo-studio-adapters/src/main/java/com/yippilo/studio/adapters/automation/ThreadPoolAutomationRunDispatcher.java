package com.yippilo.studio.adapters.automation;

import com.yippilo.studio.application.automation.AutomationWorkflowService;
import com.yippilo.studio.application.automation.port.AutomationRunDispatcher;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;

/**
 * Runs manual automation triggers ("Generate & publish now") on their own bounded thread pool so
 * the POST returns the RUNNING run immediately instead of holding the HTTP request — and whatever
 * proxy sits in front of the API — open for the minutes the workflow needs. A run that throws is
 * already recorded as FAILED on its run row by {@link AutomationWorkflowService#executeRun}, so the
 * failure is logged here and never lost. The pool is bounded: a burst of clicks cannot start an
 * unbounded number of paid runs; the excess is rejected and surfaced as {@code
 * AUTOMATION_RUN_NOT_STARTED}.
 */
public class ThreadPoolAutomationRunDispatcher implements AutomationRunDispatcher, DisposableBean {

  private static final Logger log =
      LoggerFactory.getLogger(ThreadPoolAutomationRunDispatcher.class);

  /** Runs waiting for a thread before a further trigger is rejected. */
  static final int QUEUE_CAPACITY = 16;

  private final AutomationWorkflowService workflowService;
  private final ExecutorService executor;

  public ThreadPoolAutomationRunDispatcher(
      AutomationWorkflowService workflowService,
      @Value("${yippilo.automation.run-threads:2}") int threads) {
    this.workflowService = workflowService;
    int poolSize = Math.max(1, threads);
    AtomicInteger threadCount = new AtomicInteger();
    this.executor =
        new ThreadPoolExecutor(
            poolSize,
            poolSize,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(QUEUE_CAPACITY),
            runnable -> {
              Thread thread =
                  new Thread(runnable, "yippilo-automation-run-" + threadCount.incrementAndGet());
              thread.setDaemon(true);
              return thread;
            },
            new ThreadPoolExecutor.AbortPolicy());
  }

  @Override
  public void dispatch(UUID runId) {
    try {
      executor.execute(() -> {
        try {
          workflowService.executeRun(runId);
        } catch (RuntimeException exception) {
          log.error("Automation run {} failed unexpectedly", runId, exception);
        }
      });
    } catch (RejectedExecutionException exception) {
      throw new IllegalStateException("The automation run queue is full.", exception);
    }
  }

  @Override
  public void destroy() {
    executor.shutdownNow();
  }
}
