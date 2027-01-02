package com.yippilo.studio.application.analytics.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Platform-wide usage aggregates for the admin Usage Dashboard (persona 2). Every query covers all
 * user accounts; none of them takes an owner filter.
 */
public interface AdminUsageRepository {

  /**
   * Usage rows that share provider, task, model, unit and the flags that decide whether their
   * numbers are actual, estimated or unknown.
   *
   * @param unit {@code null} when nothing was measured
   * @param measured usage was reported by the provider or counted exactly
   * @param costReported rows carry a charge confirmed by the provider or the owner
   */
  record UsageSlice(
      String providerKey,
      String providerLabel,
      String task,
      String modelKey,
      String modelLabel,
      String unit,
      boolean measured,
      boolean succeeded,
      boolean costKnown,
      boolean costReported,
      long rows,
      long attempts,
      BigDecimal quantity,
      BigDecimal estimatedCost,
      BigDecimal actualCost) {}

  /** Calls and estimated spend per time bucket (hour/day/week). */
  record UsageBucket(Instant bucketStart, long calls, BigDecimal estimatedSpend) {}

  /** Video counts per time bucket (hour/day/week). */
  record CountBucket(Instant bucketStart, long count) {}

  long countVideosCreated(Instant from, Instant to);

  long countVideosPublished(Instant from, Instant to);

  long countTerminalPublishingJobs(Instant from, Instant to);

  List<UsageSlice> usageSlices(Instant from, Instant to);

  /**
   * @param unit one of {@code hour}, {@code day}, {@code week}
   */
  List<UsageBucket> usageBuckets(Instant from, Instant to, String unit);

  List<CountBucket> videosCreatedBuckets(Instant from, Instant to, String unit);

  List<CountBucket> videosPublishedBuckets(Instant from, Instant to, String unit);
}
