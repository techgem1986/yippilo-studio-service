package com.yippilo.studio.application.analytics;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Value types returned by the admin Usage Dashboard aggregation. */
public final class AdminUsageModels {

  private AdminUsageModels() {}

  /**
   * Usage and cost of a group of calls, with actual and estimated figures never added together.
   * Usage maps are keyed by unit (token, image, character, second, minute). A {@code null} cost
   * means nothing is known, not zero.
   *
   * @param calls every attempt, including retries and failures
   * @param unpricedCalls successful calls left out of {@code estimatedCost} for lack of a price
   */
  public record Usage(
      long calls,
      long failedCalls,
      long unpricedCalls,
      Map<String, BigDecimal> actualUsage,
      Map<String, BigDecimal> estimatedUsage,
      BigDecimal estimatedCost,
      BigDecimal actualCost) {}

  /** One provider, task or model. */
  public record Breakdown(String key, String label, Usage usage) {}

  /** One time-series point (estimated spend, calls, videos created and published). */
  public record TimePoint(
      Instant bucketStart,
      long calls,
      BigDecimal estimatedSpend,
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
      Usage totals,
      BigDecimal avgEstimatedCostPerVideo,
      BigDecimal avgActualCostPerVideo,
      BigDecimal avgEstimatedCostPerPublishedVideo,
      BigDecimal avgActualCostPerPublishedVideo,
      List<Breakdown> byProvider,
      List<Breakdown> byTask,
      List<Breakdown> byModel,
      List<TimePoint> timeseries) {}
}
