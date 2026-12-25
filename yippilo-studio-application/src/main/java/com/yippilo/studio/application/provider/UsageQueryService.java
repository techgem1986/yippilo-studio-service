package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.provider.port.UsageRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.provider.GenerationUsage;
import com.yippilo.studio.domain.shared.PageResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * Workspace-scoped usage queries (FR-AI-010, FR-BILL-004..006). Aggregates keep estimated and
 * actual (provider-reported) costs distinct; unavailable values are never fabricated.
 */
public final class UsageQueryService {

  /** Usage totals per provider for the requested range. */
  public record ProviderUsageTotals(
      UUID providerId,
      int requests,
      long inputTokens,
      long outputTokens,
      BigDecimal estimatedCostUsd,
      BigDecimal actualCostUsd) {}

  /** Usage summary response for the provider hub and billing screens. */
  public record UsageSummary(
      LocalDate from,
      LocalDate to,
      int requests,
      long inputTokens,
      long outputTokens,
      BigDecimal estimatedCostUsd,
      BigDecimal actualCostUsd,
      List<ProviderUsageTotals> byProvider) {}

  private static final int MAX_RANGE_DAYS = 366;

  private final UsageRepository usageRepository;
  private final WorkspaceService workspaceService;
  private final Clock clock;

  public UsageQueryService(
      UsageRepository usageRepository, WorkspaceService workspaceService, Clock clock) {
    this.usageRepository = usageRepository;
    this.workspaceService = workspaceService;
    this.clock = clock;
  }

  public UsageSummary summary(UUID actorUserId, UUID workspaceId, LocalDate from, LocalDate to) {
    WorkspaceAccess.requireMember(workspaceService, workspaceId, actorUserId);
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    LocalDate effectiveTo = to == null ? today : to;
    LocalDate effectiveFrom = from == null ? effectiveTo.minusDays(29) : from;
    if (effectiveFrom.isAfter(effectiveTo)) {
      throw ApplicationException.validation(
          "INVALID_DATE_RANGE", "The 'from' date must not be after the 'to' date.");
    }
    if (ChronoUnit.DAYS.between(effectiveFrom, effectiveTo) > MAX_RANGE_DAYS) {
      throw ApplicationException.validation(
          "INVALID_DATE_RANGE", "Usage ranges are limited to " + MAX_RANGE_DAYS + " days.");
    }
    Instant fromInstant = effectiveFrom.atStartOfDay(ZoneOffset.UTC).toInstant();
    Instant toInstant = effectiveTo.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    List<UsageRepository.UsageTotals> totals =
        usageRepository.summarizeByProvider(workspaceId, fromInstant, toInstant);
    int requests = 0;
    long inputTokens = 0;
    long outputTokens = 0;
    BigDecimal estimated = BigDecimal.ZERO;
    BigDecimal actual = null;
    List<ProviderUsageTotals> byProvider = new java.util.ArrayList<>();
    for (UsageRepository.UsageTotals row : totals) {
      requests += (int) row.requests();
      inputTokens += row.inputTokens();
      outputTokens += row.outputTokens();
      estimated = estimated.add(row.estimatedCost());
      if (row.actualCost() != null) {
        actual = actual == null ? row.actualCost() : actual.add(row.actualCost());
      }
      byProvider.add(
          new ProviderUsageTotals(
              row.providerId(),
              (int) row.requests(),
              row.inputTokens(),
              row.outputTokens(),
              row.estimatedCost(),
              row.actualCost()));
    }
    return new UsageSummary(
        effectiveFrom,
        effectiveTo,
        requests,
        inputTokens,
        outputTokens,
        estimated,
        actual,
        byProvider);
  }

  public PageResult<GenerationUsage> usage(UUID actorUserId, UUID workspaceId, int page, int size) {
    WorkspaceAccess.requireMember(workspaceService, workspaceId, actorUserId);
    if (page < 0) {
      throw ApplicationException.validation("INVALID_PAGE", "Page must be >= 0.");
    }
    int effectiveSize = size < 1 ? 50 : Math.min(size, 200);
    long total = usageRepository.countByWorkspace(workspaceId);
    List<GenerationUsage> items =
        usageRepository.listByWorkspace(workspaceId, page * effectiveSize, effectiveSize);
    return new PageResult<>(items, page, effectiveSize, total);
  }
}
