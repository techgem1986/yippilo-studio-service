package com.yippilo.studio.api.admin;

import com.yippilo.studio.application.analytics.AdminUsageModels;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** API views of the admin Usage Dashboard aggregation. */
public final class AdminUsageDtos {

  private AdminUsageDtos() {}

  public record BreakdownResponse(
      String key,
      String label,
      long calls,
      long inputTokens,
      long outputTokens,
      BigDecimal estimatedCost,
      BigDecimal totalCost,
      double sharePercent) {

    public static BreakdownResponse from(AdminUsageModels.Breakdown row) {
      return new BreakdownResponse(
          row.key(),
          row.label(),
          row.calls(),
          row.inputTokens(),
          row.outputTokens(),
          row.estimatedCost(),
          row.totalCost(),
          row.sharePercent());
    }
  }

  public record TimePointResponse(
      Instant bucketStart, long calls, BigDecimal spend, long videosCreated, long videosPublished) {

    public static TimePointResponse from(AdminUsageModels.TimePoint point) {
      return new TimePointResponse(
          point.bucketStart(),
          point.calls(),
          point.spend(),
          point.videosCreated(),
          point.videosPublished());
    }
  }

  public record OverviewResponse(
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
      List<BreakdownResponse> byProvider,
      List<BreakdownResponse> byTask,
      List<BreakdownResponse> byModel,
      List<TimePointResponse> timeseries) {

    public static OverviewResponse from(AdminUsageModels.Overview model) {
      return new OverviewResponse(
          model.from(),
          model.to(),
          model.range(),
          model.bucket(),
          model.videosCreated(),
          model.videosPublished(),
          model.terminalPublishingJobs(),
          model.publishSuccessRate(),
          model.totalCalls(),
          model.inputTokens(),
          model.outputTokens(),
          model.estimatedSpend(),
          model.actualSpend(),
          model.totalSpend(),
          model.costBasis(),
          model.avgCostPerVideo(),
          model.avgCostPerPublishedVideo(),
          model.byProvider().stream().map(BreakdownResponse::from).toList(),
          model.byTask().stream().map(BreakdownResponse::from).toList(),
          model.byModel().stream().map(BreakdownResponse::from).toList(),
          model.timeseries().stream().map(TimePointResponse::from).toList());
    }
  }
}
