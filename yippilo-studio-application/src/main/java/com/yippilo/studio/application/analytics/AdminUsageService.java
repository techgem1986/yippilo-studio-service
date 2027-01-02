package com.yippilo.studio.application.analytics;

import com.yippilo.studio.application.analytics.AdminUsageModels.Breakdown;
import com.yippilo.studio.application.analytics.AdminUsageModels.Overview;
import com.yippilo.studio.application.analytics.AdminUsageModels.TimePoint;
import com.yippilo.studio.application.analytics.AdminUsageModels.Usage;
import com.yippilo.studio.application.analytics.UsageRange.Bucket;
import com.yippilo.studio.application.analytics.UsageRange.Preset;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository.CountBucket;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository.UsageBucket;
import com.yippilo.studio.application.analytics.port.AdminUsageRepository.UsageSlice;
import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.shared.ApplicationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

/**
 * Admin Usage Dashboard aggregation (persona 2): videos created vs published, usage and cost over a
 * selectable time range per provider/model/task, average cost per video and a time series. Actual
 * and estimated figures are reported separately.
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
    List<UsageSlice> slices = repository.usageSlices(effectiveFrom, effectiveTo);
    Usage totals = total(slices);

    return new Overview(
        effectiveFrom,
        effectiveTo,
        preset.name(),
        parsedBucket.name(),
        videosCreated,
        videosPublished,
        terminal,
        ratio(videosPublished, terminal),
        totals,
        perVideo(totals.estimatedCost(), videosCreated),
        perVideo(totals.actualCost(), videosCreated),
        perVideo(totals.estimatedCost(), videosPublished),
        perVideo(totals.actualCost(), videosPublished),
        breakdown(slices, UsageSlice::providerKey, UsageSlice::providerLabel),
        breakdown(slices, UsageSlice::task, UsageSlice::task),
        breakdown(slices, UsageSlice::modelKey, UsageSlice::modelLabel),
        mergeSeries(
            repository.usageBuckets(effectiveFrom, effectiveTo, unit),
            repository.videosCreatedBuckets(effectiveFrom, effectiveTo, unit),
            repository.videosPublishedBuckets(effectiveFrom, effectiveTo, unit)));
  }

  /** Groups by key; the costliest group comes first, then the busiest. */
  private static List<Breakdown> breakdown(
      List<UsageSlice> slices,
      Function<UsageSlice, String> key,
      Function<UsageSlice, String> label) {
    Map<String, List<UsageSlice>> groups = new LinkedHashMap<>();
    for (UsageSlice slice : slices) {
      groups.computeIfAbsent(key.apply(slice), ignored -> new ArrayList<>()).add(slice);
    }
    Comparator<Breakdown> order =
        Comparator.<Breakdown, BigDecimal>comparing(
                row -> row.usage().estimatedCost(),
                Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(row -> row.usage().calls(), Comparator.reverseOrder())
            .thenComparing(Breakdown::label);
    return groups.entrySet().stream()
        .map(group ->
            new Breakdown(
                group.getKey(), label.apply(group.getValue().get(0)), total(group.getValue())))
        .sorted(order)
        .toList();
  }

  private static Usage total(List<UsageSlice> slices) {
    long calls = 0;
    long failed = 0;
    long unpriced = 0;
    Map<String, BigDecimal> actualUsage = new TreeMap<>();
    Map<String, BigDecimal> estimatedUsage = new TreeMap<>();
    BigDecimal estimatedCost = null;
    BigDecimal actualCost = null;
    for (UsageSlice slice : slices) {
      calls += slice.attempts();
      // A successful row's earlier attempts were retries that failed.
      failed += slice.succeeded() ? slice.attempts() - slice.rows() : slice.attempts();
      if (slice.succeeded() && slice.unit() != null) {
        (slice.measured() ? actualUsage : estimatedUsage)
            .merge(slice.unit(), slice.quantity(), BigDecimal::add);
      }
      if (slice.costReported()) {
        actualCost = add(actualCost, slice.actualCost());
      } else if (slice.succeeded()) {
        if (slice.costKnown()) {
          estimatedCost = add(estimatedCost, slice.estimatedCost());
        } else {
          unpriced += slice.rows();
        }
      }
    }
    return new Usage(
        calls, failed, unpriced, actualUsage, estimatedUsage, estimatedCost, actualCost);
  }

  private static BigDecimal add(BigDecimal sum, BigDecimal value) {
    return sum == null ? value : sum.add(value);
  }

  private static List<TimePoint> mergeSeries(
      List<UsageBucket> usage, List<CountBucket> created, List<CountBucket> published) {
    Map<Instant, long[]> counts = new TreeMap<>();
    Map<Instant, BigDecimal> spend = new TreeMap<>();
    for (UsageBucket bucket : usage) {
      counts.computeIfAbsent(bucket.bucketStart(), key -> new long[3])[0] += bucket.calls();
      spend.merge(bucket.bucketStart(), bucket.estimatedSpend(), BigDecimal::add);
    }
    for (CountBucket bucket : created) {
      counts.computeIfAbsent(bucket.bucketStart(), key -> new long[3])[1] += bucket.count();
    }
    for (CountBucket bucket : published) {
      counts.computeIfAbsent(bucket.bucketStart(), key -> new long[3])[2] += bucket.count();
    }
    List<TimePoint> points = new ArrayList<>(counts.size());
    for (Map.Entry<Instant, long[]> entry : counts.entrySet()) {
      long[] values = entry.getValue();
      points.add(
          new TimePoint(
              entry.getKey(),
              values[0],
              spend.getOrDefault(entry.getKey(), BigDecimal.ZERO),
              values[1],
              values[2]));
    }
    return points;
  }

  private static double ratio(long numerator, long denominator) {
    return denominator <= 0
        ? 0.0
        : BigDecimal.valueOf(numerator / (double) denominator)
            .setScale(4, RoundingMode.HALF_UP)
            .doubleValue();
  }

  private static BigDecimal perVideo(BigDecimal cost, long videos) {
    return cost == null || videos <= 0
        ? null
        : cost.divide(BigDecimal.valueOf(videos), 6, RoundingMode.HALF_UP);
  }
}
