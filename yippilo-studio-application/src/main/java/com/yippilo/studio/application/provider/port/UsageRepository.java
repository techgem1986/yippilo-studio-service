package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.GenerationUsage;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UsageRepository {

  /** Aggregated usage totals for one provider over a time range. */
  record UsageTotals(
      UUID providerId,
      long requests,
      long inputTokens,
      long outputTokens,
      BigDecimal estimatedCost,
      BigDecimal actualCost) {}

  void insert(GenerationUsage usage);

  boolean existsForReservation(UUID reservationId);

  Optional<GenerationUsage> findByReservationId(UUID reservationId);

  /** Newest-first workspace usage records. */
  List<GenerationUsage> listByWorkspace(UUID workspaceId, int offset, int limit);

  long countByWorkspace(UUID workspaceId);

  /** Per-provider aggregates within a half-open time range [from, to). */
  List<UsageTotals> summarizeByProvider(UUID workspaceId, Instant from, Instant to);
}
