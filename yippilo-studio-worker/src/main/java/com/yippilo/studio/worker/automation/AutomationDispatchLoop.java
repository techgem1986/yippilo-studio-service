package com.yippilo.studio.worker.automation;

import com.yippilo.studio.application.automation.AutomationWorkflowService;
import com.yippilo.studio.application.automation.port.AutomationDispatchQueue;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Consumes durable automation requests without replaying runs that may have made paid calls. */
@Component
@Profile({"worker", "local"})
public class AutomationDispatchLoop implements SmartLifecycle {

  private static final Logger log = LoggerFactory.getLogger(AutomationDispatchLoop.class);
  private final AutomationDispatchQueue queue;
  private final AutomationWorkflowService workflow;
  private final int concurrency;
  private final long intervalMs;
  private final List<Thread> threads = new ArrayList<>();
  private volatile boolean running;

  public AutomationDispatchLoop(
      AutomationDispatchQueue queue,
      AutomationWorkflowService workflow,
      @Value("${yippilo.automation.run-threads:2}") int concurrency,
      @Value("${yippilo.automation.dispatch-poll-interval-ms:3000}") long intervalMs) {
    this.queue = queue;
    this.workflow = workflow;
    this.concurrency = Math.max(1, Math.min(16, concurrency));
    this.intervalMs = Math.max(250, intervalMs);
  }

  @Override
  public synchronized void start() {
    if (running) return;
    running = true;
    for (int i = 0; i < concurrency; i++) {
      Thread thread = new Thread(this::poll, "yippilo-automation-dispatch-" + (i + 1));
      thread.setDaemon(true);
      threads.add(thread);
      thread.start();
    }
  }

  private void poll() {
    while (running) {
      try {
        Optional<UUID> runId = queue.claimNext();
        if (runId.isPresent()) {
          UUID id = runId.get();
          try {
            workflow.executeRun(id);
            queue.markFinished(id);
          } catch (RuntimeException exception) {
            log.error("Automation run {} has an uncertain dispatch outcome; review before retrying",
                id, exception);
          }
          continue;
        }
      } catch (RuntimeException exception) {
        log.error("Could not claim automation dispatch", exception);
      }
      try {
        Thread.sleep(intervalMs);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        return;
      }
    }
  }

  @Override
  public synchronized void stop() {
    running = false;
    threads.forEach(Thread::interrupt);
    threads.clear();
  }

  @Override
  public boolean isRunning() {
    return running;
  }
}
