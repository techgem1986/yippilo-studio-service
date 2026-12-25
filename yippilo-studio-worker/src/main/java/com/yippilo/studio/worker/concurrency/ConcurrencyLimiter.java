package com.yippilo.studio.worker.concurrency;

import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Bounds concurrent execution for a worker queue so one expensive workload (for example video
 * rendering) cannot starve the rest of the worker process.
 */
public final class ConcurrencyLimiter {

  private final int maxConcurrent;
  private final Semaphore permits;

  public ConcurrencyLimiter(int maxConcurrent) {
    if (maxConcurrent < 1) {
      throw new IllegalArgumentException("maxConcurrent must be >= 1");
    }
    this.maxConcurrent = maxConcurrent;
    this.permits = new Semaphore(maxConcurrent, true);
  }

  public <T> T run(Supplier<T> work) {
    Objects.requireNonNull(work, "work");
    acquire();
    try {
      return work.get();
    } finally {
      permits.release();
    }
  }

  public void run(Runnable work) {
    Objects.requireNonNull(work, "work");
    run(() -> {
      work.run();
      return null;
    });
  }

  public int maxConcurrent() {
    return maxConcurrent;
  }

  public int availablePermits() {
    return permits.availablePermits();
  }

  private void acquire() {
    try {
      permits.acquire();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while waiting for a worker permit", interrupted);
    }
  }
}
