package com.yippilo.studio.worker.lifecycle;

import java.util.concurrent.CountDownLatch;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Keeps the non-web worker process alive until shutdown. RabbitMQ consumers and the scheduler will
 * later provide non-daemon threads; until then this lifecycle bean holds the JVM open and releases
 * it on graceful shutdown. Not active in tests or the web-capable local profile.
 */
@Component
@Profile("worker & !test")
public class WorkerProcessKeepAlive implements SmartLifecycle {

  private volatile boolean running;
  private volatile Thread keeper;

  @Override
  public void start() {
    CountDownLatch latch = new CountDownLatch(1);
    Thread thread =
        new Thread(
            () -> {
              try {
                latch.await();
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
              }
            },
            "yippilo-worker-keepalive");
    thread.setDaemon(false);
    thread.start();
    keeper = thread;
    running = true;
  }

  @Override
  public void stop() {
    running = false;
    Thread thread = keeper;
    if (thread != null) {
      thread.interrupt();
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }
}
