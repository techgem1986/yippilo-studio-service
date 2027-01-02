package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.SpendReservation;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SpendReservationRepository {

  Optional<SpendReservation> findByIdempotencyKey(String idempotencyKey);

  Optional<SpendReservation> findByIdForUpdate(UUID id);

  List<SpendReservation> listUncertainByUser(UUID userId);

  List<SpendReservation> listUncertain();

  void insert(SpendReservation reservation);

  void update(SpendReservation reservation);

  /** Committed spend for a credential since the given instant (open reservations + debits). */
  BigDecimal sumByCredentialSince(UUID credentialId, Instant since);

  /** Committed spend for a whole user since the given instant. */
  BigDecimal sumByUserSince(UUID userId, Instant since);

  /** Committed spend for a series since the given instant. */
  BigDecimal sumBySeriesSince(UUID seriesId, Instant since);
}
