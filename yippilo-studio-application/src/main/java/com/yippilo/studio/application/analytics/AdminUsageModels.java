package com.yippilo.studio.application.analytics;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Value types returned by the admin Usage Dashboard aggregation. */
public final class AdminUsageModels {

  private AdminUsageModels() {}

  /** One breakdown row with its share of total spend. */
  public record Breakdown(
      String key,
      String label,
      long calls,
      long inputTokens,
      long outputTokens,
      BigDecimal estimatedCost,
      BigDecimal totalCost,
      double sharePercent) {}

  /** One time-series point (spend, calls, videos created and published in the bucket). */
  public record TimePoint(
      Instant bucketStart,
      long calls,
      BigDecimal spend,
      long videosCreated,
      long videosPublished) {}

  /** Complete payload of the Usage Dashboard for one range. */
  public record Overview(
      Instant from,
      Instant to,
      String range,
      String bucket,
      long videosCreated,
      long videosPublished,
      long terminalPublishingJobs,
      double publishSuccessRate,
      long totalCalls,
      long inputTokens,
      long outputTokens,
      BigDecimal estimatedSpend,
      BigDecimal actualSpend,
      BigDecimal totalSpend,
      String costBasis,
      BigDecimal avgCostPerVideo,
      BigDecimal avgCostPerPublishedVideo,
      List<Breakdown> byProvider,
      List<Breakdown> byTask,
      List<Breakdown> byModel,
      List<TimePoint> timeseries) {}
}
