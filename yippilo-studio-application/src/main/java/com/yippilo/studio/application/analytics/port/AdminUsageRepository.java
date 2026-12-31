package com.yippilo.studio.application.analytics.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Platform-wide usage aggregates for the admin Usage Dashboard (persona 2). Every query covers all
 * user accounts; none of them takes an owner filter.
 */
public interface AdminUsageRepository {

  /** Totals across one time range; {@code actualCostRows} counts rows reporting provider cost. */
  record UsageTotals(
      long calls,
      long inputTokens,
      long outputTokens,
      BigDecimal estimatedCost,
      BigDecimal actualCost,
      BigDecimal totalCost,
      long actualCostRows) {}

  /** One breakdown bucket (provider, task or model) with call counts and cost totals. */
  record BreakdownRow(
      String key,
      String label,
      long calls,
      long inputTokens,
      long outputTokens,
      BigDecimal estimatedCost,
      BigDecimal totalCost) {}

  /** Usage per time bucket (hour/day/week). */
  record UsageBucket(Instant bucketStart, long calls, BigDecimal spend) {}

  /** Video counts per time bucket (hour/day/week). */
  record CountBucket(Instant bucketStart, long count) {}

  long countVideosCreated(Instant from, Instant to);

  long countVideosPublished(Instant from, Instant to);

  long countTerminalPublishingJobs(Instant from, Instant to);

  UsageTotals usageTotals(Instant from, Instant to);

  List<BreakdownRow> usageByProvider(Instant from, Instant to);

  List<BreakdownRow> usageByTask(Instant from, Instant to);

  List<BreakdownRow> usageByModel(Instant from, Instant to);

  /**
   * @param unit one of {@code hour}, {@code day}, {@code week}
   */
  List<UsageBucket> usageBuckets(Instant from, Instant to, String unit);

  List<CountBucket> videosCreatedBuckets(Instant from, Instant to, String unit);

  List<CountBucket> videosPublishedBuckets(Instant from, Instant to, String unit);
}
