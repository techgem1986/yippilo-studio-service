package com.yippilo.studio.application.analytics;

import com.yippilo.studio.application.analytics.AdminUsageModels.Breakdown;
import com.yippilo.studio.application.analytics.AdminUsageModels.Overview;
import com.yippilo.studio.application.analytics.AdminUsageModels.TimePoint;
import com.yippilo.studio.application.analytics.UsageRange.Bucket;
import com.yippilo.studio.application.analytics.UsageRange.Preset;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository.BreakdownRow;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository.CountBucket;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository.UsageBucket;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository.UsageTotals;
import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.shared.ApplicationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Admin Usage Dashboard aggregation (persona 2): total videos created vs published, total usage and
 * spend over a selectable time range, average cost per video (and per published video as the ROI
 * proxy), API-wise consumption per provider/model/task and a spend/volume time series.
 */
public final class AdminUsageService {

  private static final long MAX_RANGE_DAYS = 366;

  private final AdminUsageRepository repository;
  private final AdminGuard adminGuard;
  private final Clock clock;

  public AdminUsageService(AdminUsageRepository repository, AdminGuard adminGuard, Clock clock) {
    this.repository = repository;
    this.adminGuard = adminGuard;
    this.clock = clock;
  }

  public Overview overview(
      UUID actorUserId, Instant from, Instant to, String range, String bucket) {
    adminGuard.requireAdmin(actorUserId);
    Instant now = clock.instant();
    Preset preset = Preset.parse(range);
    Instant effectiveTo = to == null ? now : to;
    Instant effectiveFrom = from == null ? effectiveTo.minus(preset.window()) : from;
    if (!effectiveFrom.isBefore(effectiveTo)) {
      throw ApplicationException.validation(
          "INVALID_USAGE_RANGE", "The 'from' instant must be before the 'to' instant.");
    }
    if (Duration.between(effectiveFrom, effectiveTo).toDays() > MAX_RANGE_DAYS) {
      throw ApplicationException.validation(
          "INVALID_USAGE_RANGE", "Usage ranges are limited to " + MAX_RANGE_DAYS + " days.");
    }
    Bucket parsedBucket =
        bucket == null || bucket.isBlank() ? preset.defaultBucket() : Bucket.parse(bucket);
    String unit = parsedBucket.name().toLowerCase(Locale.ROOT);

    long videosCreated = repository.countVideosCreated(effectiveFrom, effectiveTo);
    long videosPublished = repository.countVideosPublished(effectiveFrom, effectiveTo);
    long terminal = repository.countTerminalPublishingJobs(effectiveFrom, effectiveTo);
    UsageTotals totals = repository.usageTotals(effectiveFrom, effectiveTo);

    return new Overview(
        effectiveFrom,
        effectiveTo,
        preset.name(),
        parsedBucket.name(),
        videosCreated,
        videosPublished,
        terminal,
        ratio(videosPublished, terminal),
        totals.calls(),
        totals.inputTokens(),
        totals.outputTokens(),
        scale(totals.estimatedCost()),
        scale(totals.actualCost()),
        scale(totals.totalCost()),
        costBasis(totals),
        perVideo(totals.totalCost(), videosCreated),
        perVideo(totals.totalCost(), videosPublished),
        withShares(repository.usageByProvider(effectiveFrom, effectiveTo), totals.totalCost()),
        withShares(repository.usageByTask(effectiveFrom, effectiveTo), totals.totalCost()),
        withShares(repository.usageByModel(effectiveFrom, effectiveTo), totals.totalCost()),
        mergeSeries(
            repository.usageBuckets(effectiveFrom, effectiveTo, unit),
            repository.videosCreatedBuckets(effectiveFrom, effectiveTo, unit),
            repository.videosPublishedBuckets(effectiveFrom, effectiveTo, unit)));
  }

  private static List<Breakdown> withShares(List<BreakdownRow> rows, BigDecimal total) {
    List<Breakdown> out = new ArrayList<>(rows.size());
    for (BreakdownRow row : rows) {
      out.add(
          new Breakdown(
              row.key(),
              row.label(),
              row.calls(),
              row.inputTokens(),
              row.outputTokens(),
              scale(row.estimatedCost()),
              scale(row.totalCost()),
              percent(row.totalCost(), total)));
    }
    return out;
  }

  private static List<TimePoint> mergeSeries(
      List<UsageBucket> usage, List<CountBucket> created, List<CountBucket> published) {
    Map<Instant, long[]> counts = new TreeMap<>();
    Map<Instant, BigDecimal> spend = new TreeMap<>();
    for (UsageBucket bucket : usage) {
      counts.computeIfAbsent(bucket.bucketStart(), key -> new long[4])[0] += bucket.calls();
      spend.merge(bucket.bucketStart(), bucket.spend(), BigDecimal::add);
    }
    for (CountBucket bucket : created) {
      counts.computeIfAbsent(bucket.bucketStart(), key -> new long[4])[2] += bucket.count();
    }
    for (CountBucket bucket : published) {
      counts.computeIfAbsent(bucket.bucketStart(), key -> new long[4])[3] += bucket.count();
    }
    List<TimePoint> points = new ArrayList<>(counts.size());
    for (Map.Entry<Instant, long[]> entry : counts.entrySet()) {
      long[] values = entry.getValue();
      points.add(
          new TimePoint(
              entry.getKey(),
              values[0],
              scale(spend.getOrDefault(entry.getKey(), BigDecimal.ZERO)),
              values[2],
              values[3]));
    }
    return points;
  }

  private static String costBasis(UsageTotals totals) {
    if (totals.calls() == 0 || totals.actualCostRows() == 0) {
      return "ESTIMATED";
    }
    return totals.actualCostRows() >= totals.calls() ? "ACTUAL" : "MIXED";
  }

  private static double ratio(long numerator, long denominator) {
    return denominator <= 0 ? 0.0 : round(numerator / (double) denominator, 4);
  }

  private static double percent(BigDecimal part, BigDecimal total) {
    if (total == null || total.signum() == 0) {
      return 0.0;
    }
    return round(part.doubleValue() / total.doubleValue() * 100.0, 2);
  }

  private static BigDecimal perVideo(BigDecimal spend, long videos) {
    return videos <= 0 ? null : spend.divide(BigDecimal.valueOf(videos), 6, RoundingMode.HALF_UP);
  }

  private static BigDecimal scale(BigDecimal value) {
    return (value == null ? BigDecimal.ZERO : value).setScale(6, RoundingMode.HALF_UP);
  }

  private static double round(double value, int places) {
    return BigDecimal.valueOf(value).setScale(places, RoundingMode.HALF_UP).doubleValue();
  }
}
