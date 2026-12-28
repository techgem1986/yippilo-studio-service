package com.yippilo.studio.worker.automation;

import com.yippilo.studio.application.automation.AutomationSchedulerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Bounded due-work scanner for series automation (T059): scans due automation configurations and
 * executes their workflows on the worker role (or the single-process local profile). Disabled in
 * the api role and in tests, where integration tests call the scheduler service directly.
 */
@Component
@Profile({"worker", "local"})
public class AutomationSchedulerLoop implements SmartLifecycle {

  private static final Logger log = LoggerFactory.getLogger(AutomationSchedulerLoop.class);

  private final AutomationSchedulerService schedulerService;
  private final long intervalMs;
  private volatile boolean running;
  private volatile Thread thread;

  public AutomationSchedulerLoop(
      AutomationSchedulerService schedulerService,
      @Value("${yippilo.automation.poll-interval-ms:30000}") long intervalMs) {
    this.schedulerService = schedulerService;
    this.intervalMs = Math.max(1000L, intervalMs);
  }

  @Override
  public void start() {
    if (running) {
      return;
    }
    running = true;
    thread =
        new Thread(
            () -> {
              while (running) {
                try {
                  AutomationSchedulerService.TickResult result = schedulerService.tick();
                  if (result.claimed() > 0) {
                    log.info(
                        "Automation tick: {} claimed, {} succeeded, {} failed",
                        result.claimed(),
                        result.succeeded(),
                        result.failed());
                  }
                } catch (RuntimeException exception) {
                  log.warn("Automation scheduler tick failed: {}", exception.getMessage());
                }
                try {
                  Thread.sleep(intervalMs);
                } catch (InterruptedException exception) {
                  Thread.currentThread().interrupt();
                  return;
                }
              }
            },
            "yippilo-automation-scheduler");
    thread.setDaemon(true);
    thread.start();
  }

  @Override
  public void stop() {
    running = false;
    Thread current = thread;
    if (current != null) {
      current.interrupt();
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }
}
