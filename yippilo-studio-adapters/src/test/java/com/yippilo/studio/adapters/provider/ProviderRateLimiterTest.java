package com.yippilo.studio.adapters.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class ProviderRateLimiterTest {

  private static final long SECOND = 1_000_000_000L;

  private final AtomicLong clock = new AtomicLong();
  private final List<Long> sleeps = new ArrayList<>();

  private ProviderRateLimiter limiter(int requestsPerMinute, Duration minInterval) {
    return new ProviderRateLimiter(requestsPerMinute, minInterval, clock::get, sleeps::add);
  }

  @Test
  void spacesConsecutiveRequestsByTheMinimumInterval() {
    ProviderRateLimiter limiter = limiter(0, Duration.ofSeconds(3));

    assertThat(limiter.acquire("account")).isZero();
    assertThat(limiter.acquire("account")).isEqualTo(3 * SECOND);

    assertThat(sleeps).containsExactly(3 * SECOND);
  }

  @Test
  void holdsBackRequestsBeyondTheRollingMinuteBudget() {
    ProviderRateLimiter limiter = limiter(2, Duration.ZERO);

    limiter.acquire("account");
    limiter.acquire("account");
    long waited = limiter.acquire("account");

    assertThat(waited).isEqualTo(60 * SECOND);
  }

  @Test
  void tracksBudgetsPerAccount() {
    ProviderRateLimiter limiter = limiter(1, Duration.ZERO);

    limiter.acquire("account-a");
    assertThat(limiter.acquire("account-b")).isZero();
    assertThat(limiter.acquire("account-a")).isEqualTo(60 * SECOND);
  }

  @Test
  void freesBudgetAsTheWindowSlides() {
    ProviderRateLimiter limiter = limiter(1, Duration.ZERO);
    limiter.acquire("account");
    clock.addAndGet(61 * SECOND);

    assertThat(limiter.acquire("account")).isZero();
  }

  @Test
  void disabledLimiterNeverWaits() {
    ProviderRateLimiter limiter = ProviderRateLimiter.disabled();

    assertThat(limiter.enabled()).isFalse();
    for (int index = 0; index < 50; index++) {
      assertThat(limiter.acquire("account")).isZero();
    }
    assertThat(sleeps).isEmpty();
  }

  @Test
  void defaultWorkersAiPolicyStaysInsideCloudflaresDocumentedLimits() {
    CloudflareWorkersAiThrottle throttle = CloudflareWorkersAiThrottle.defaults();

    // Cloudflare documents 300 text requests/min and 720 text-to-image requests/min per account.
    assertThat(throttle.requestsPerMinute()).isLessThanOrEqualTo(300);
    assertThat(throttle.imageRequestsPerMinute()).isLessThanOrEqualTo(720);
    assertThat(throttle.imageMinInterval()).isPositive();
    assertThat(throttle.capacityRetries()).isPositive();
    assertThat(throttle.capacityBackoff()).isPositive();
  }
}
