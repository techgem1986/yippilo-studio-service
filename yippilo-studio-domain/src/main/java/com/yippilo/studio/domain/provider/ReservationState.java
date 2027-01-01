package com.yippilo.studio.domain.provider;

/** Lifecycle of an atomic spend reservation taken before a paid provider call. */
public enum ReservationState {
  RESERVED,
  UNCERTAIN,
  DEBITED,
  RELEASED
}
