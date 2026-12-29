package com.yippilo.studio.adapters.provider;

import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Client-side pacer for a provider's API calls (FR-AI-014). Callers reserve a send slot before
 * making the request, so the account never exceeds {@code requestsPerMinute} inside a rolling
 * minute and never sends two requests closer together than {@code minInterval}.
 *
 * <p>Slots are reserved under a per-key lock and the wait happens outside the lock, so concurrent
 * callers queue up in reservation order instead of thundering against the provider. Pacing is
 * deliberately below the provider's documented limits: bursts of image generations are what trigger
 * Cloudflare Workers AI's {@code 3040} "Out of capacity" rejections even when the raw per-minute
 * allowance has not been reached.
 */
public final class ProviderRateLimiter {

  /** Test seam for the wait itself. */
  interface Sleeper {
    void sleepNanos(long nanos);
  }

  private static final long WINDOW_NANOS = Duration.ofMinutes(1).toNanos();

  private static final Sleeper SYSTEM_SLEEPER =
      nanos -> {
        try {
          Thread.sleep(Math.max(1L, nanos / 1_000_000L));
        } catch (InterruptedException exception) {
          Thread.currentThread().interrupt();
          throw new ProviderCallException(
              ProviderFailureType.UNAVAILABLE,
              "Interrupted while waiting for the provider rate limit.");
        }
      };

  private static final class Bucket {
    private final Deque<Long> issued = new ArrayDeque<>();
    private long lastIssued = Long.MIN_VALUE / 2;
  }

  private final int requestsPerMinute;
  private final long minIntervalNanos;
  private final LongSupplier nanoClock;
  private final Sleeper sleeper;
  private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

  public ProviderRateLimiter(int requestsPerMinute, Duration minInterval) {
    this(requestsPerMinute, minInterval, System::nanoTime, SYSTEM_SLEEPER);
  }

  ProviderRateLimiter(
      int requestsPerMinute, Duration minInterval, LongSupplier nanoClock, Sleeper sleeper) {
    this.requestsPerMinute = Math.max(0, requestsPerMinute);
    this.minIntervalNanos =
        minInterval == null || minInterval.isNegative() ? 0L : minInterval.toNanos();
    this.nanoClock = nanoClock;
    this.sleeper = sleeper;
  }

  /** A limiter that never waits. */
  public static ProviderRateLimiter disabled() {
    return new ProviderRateLimiter(0, Duration.ZERO);
  }

  public boolean enabled() {
    return requestsPerMinute > 0 || minIntervalNanos > 0;
  }

  /**
   * Blocks until the caller may send its request for {@code key} (for example one provider account)
   * and returns how long it waited, in nanoseconds.
   */
  public long acquire(String key) {
    if (!enabled()) {
      return 0L;
    }
    Bucket bucket = buckets.computeIfAbsent(key == null ? "" : key, ignored -> new Bucket());
    long now = nanoClock.getAsLong();
    long slot;
    synchronized (bucket) {
      while (!bucket.issued.isEmpty() && now - bucket.issued.peekFirst() >= WINDOW_NANOS) {
        bucket.issued.removeFirst();
      }
      long candidate = now;
      if (minIntervalNanos > 0) {
        candidate = Math.max(candidate, bucket.lastIssued + minIntervalNanos);
      }
      if (requestsPerMinute > 0 && bucket.issued.size() >= requestsPerMinute) {
        candidate = Math.max(candidate, bucket.issued.peekFirst() + WINDOW_NANOS);
      }
      bucket.lastIssued = candidate;
      bucket.issued.addLast(candidate);
      slot = candidate;
    }
    long wait = slot - now;
    if (wait > 0) {
      sleeper.sleepNanos(wait);
    }
    return Math.max(0L, wait);
  }
}
