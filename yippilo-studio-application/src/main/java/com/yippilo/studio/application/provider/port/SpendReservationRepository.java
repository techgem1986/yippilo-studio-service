package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.SpendReservation;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface SpendReservationRepository {

  Optional<SpendReservation> findByIdempotencyKey(String idempotencyKey);

  Optional<SpendReservation> findByIdForUpdate(UUID id);

  void insert(SpendReservation reservation);

  void update(SpendReservation reservation);

  /** Committed spend for a credential since the given instant (open reservations + debits). */
  BigDecimal sumByCredentialSince(UUID credentialId, Instant since);

  /** Committed spend for a whole workspace since the given instant. */
  BigDecimal sumByWorkspaceSince(UUID workspaceId, Instant since);

  /** Committed spend for a series since the given instant. */
  BigDecimal sumBySeriesSince(UUID seriesId, Instant since);
}
