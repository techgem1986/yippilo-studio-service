package com.yippilo.studio.worker.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ConcurrencyLimiterTest {

  @Test
  void rejectsNonPositiveLimits() {
    assertThatThrownBy(() -> new ConcurrencyLimiter(0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void limitsParallelExecutionAndReleasesPermits() throws Exception {
    ConcurrencyLimiter limiter = new ConcurrencyLimiter(1);
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger running = new AtomicInteger();
    AtomicInteger maxObserved = new AtomicInteger();

    Thread first =
        Thread.ofVirtual()
            .start(() ->
                limiter.run(() -> {
                  maxObserved.accumulateAndGet(running.incrementAndGet(), Math::max);
                  started.countDown();
                  try {
                    release.await(5, TimeUnit.SECONDS);
                  } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                  } finally {
                    running.decrementAndGet();
                  }
                }));

    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(limiter.availablePermits()).isZero();

    Thread second =
        Thread.ofVirtual()
            .start(() ->
                limiter.run(() -> {
                  maxObserved.accumulateAndGet(running.incrementAndGet(), Math::max);
                  running.decrementAndGet();
                }));

    release.countDown();
    first.join(Duration.ofSeconds(5));
    second.join(Duration.ofSeconds(5));

    assertThat(maxObserved.get()).isEqualTo(1);
    assertThat(limiter.availablePermits()).isEqualTo(1);
  }
}
