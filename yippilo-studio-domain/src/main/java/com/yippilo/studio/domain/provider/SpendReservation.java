package com.yippilo.studio.domain.provider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Atomic spend reservation taken before a paid provider call (FR-AI-012, FR-BILL-008). The
 * reservation is settled with the final cost on success or released on failure; a settled value
 * larger than the reservation is recorded as-is so budget overruns stay observable.
 */
public record SpendReservation(
    UUID id,
    UUID userId,
    UUID credentialId,
    UUID providerId,
    UUID modelId,
    UUID seriesId,
    TaskType task,
    String idempotencyKey,
    String currency,
    BigDecimal reservedAmount,
    BigDecimal settledAmount,
    ReservationState state,
    Instant createdAt,
    Instant updatedAt) {

  public SpendReservation {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(credentialId, "credentialId");
    Objects.requireNonNull(providerId, "providerId");
    Objects.requireNonNull(task, "task");
    if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 200) {
      throw new IllegalArgumentException("idempotencyKey must be 1..200 characters");
    }
    if (reservedAmount == null || reservedAmount.signum() < 0) {
      throw new IllegalArgumentException("reservedAmount must be >= 0");
    }
    Objects.requireNonNull(state, "state");
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public SpendReservation settled(BigDecimal finalAmount, Instant now) {
    if (finalAmount == null || finalAmount.signum() < 0) {
      throw new IllegalArgumentException("finalAmount must be >= 0");
    }
    return new SpendReservation(
        id,
        userId,
        credentialId,
        providerId,
        modelId,
        seriesId,
        task,
        idempotencyKey,
        currency,
        reservedAmount,
        finalAmount,
        ReservationState.DEBITED,
        createdAt,
        now);
  }

  public SpendReservation released(Instant now) {
    return new SpendReservation(
        id,
        userId,
        credentialId,
        providerId,
        modelId,
        seriesId,
        task,
        idempotencyKey,
        currency,
        reservedAmount,
        settledAmount,
        ReservationState.RELEASED,
        createdAt,
        now);
  }

  public SpendReservation uncertain(Instant now) {
    return new SpendReservation(
        id, userId, credentialId, providerId, modelId, seriesId, task, idempotencyKey, currency,
        reservedAmount, settledAmount, ReservationState.UNCERTAIN, createdAt, now);
  }
}
