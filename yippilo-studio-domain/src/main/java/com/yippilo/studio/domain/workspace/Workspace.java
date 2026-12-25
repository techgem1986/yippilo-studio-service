package com.yippilo.studio.domain.workspace;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Tenant boundary for every workspace-owned record. */
public record Workspace(
    UUID id,
    String name,
    WorkspaceType type,
    UUID ownerId,
    String timezone,
    String currency,
    Instant createdAt) {

  public Workspace {
    Objects.requireNonNull(id, "id");
    if (name == null || name.isBlank() || name.length() > 160) {
      throw new IllegalArgumentException("name must be 1..160 characters");
    }
    name = name.trim();
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(ownerId, "ownerId");
    if (timezone == null || timezone.isBlank()) {
      throw new IllegalArgumentException("timezone must not be blank");
    }
    timezone = timezone.trim();
    if (currency == null || !currency.trim().toUpperCase(Locale.ROOT).matches("[A-Z]{3}")) {
      throw new IllegalArgumentException("currency must be a 3-letter ISO code");
    }
    currency = currency.trim().toUpperCase(Locale.ROOT);
    Objects.requireNonNull(createdAt, "createdAt");
  }

  public Workspace update(String newName, String newTimezone, String newCurrency) {
    return new Workspace(
        id,
        newName == null ? name : newName,
        type,
        ownerId,
        newTimezone == null ? timezone : newTimezone,
        newCurrency == null ? currency : newCurrency,
        createdAt);
  }
}
