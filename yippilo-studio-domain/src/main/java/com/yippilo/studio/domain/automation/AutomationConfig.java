package com.yippilo.studio.domain.automation;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Per-series automation configuration (FR-AUTO-001..008): recurrence with timezone, publishing
 * destinations, automatic publishing, per-step approval gates, budget overrides and pause state.
 * {@code nextRunAt} is the next scheduled slot; the scheduler only claims a configuration while it
 * is enabled, not paused and due.
 */
public record AutomationConfig(
    UUID id,
    UUID userId,
    UUID seriesId,
    boolean enabled,
    boolean paused,
    AutomationFrequency frequency,
    LocalTime timeOfDay,
    List<Integer> daysOfWeek,
    String timezone,
    List<String> destinations,
    List<UUID> socialAccountIds,
    boolean autoPublish,
    AutomationApprovalMode scriptApproval,
    AutomationApprovalMode videoApproval,
    AutomationApprovalMode publishingApproval,
    Map<String, Object> budget,
    Instant nextRunAt,
    Instant lastRunAt,
    String pauseReason,
    UUID createdBy,
    Instant createdAt,
    Instant updatedAt) {

  /** Supported publishing destinations, matching the social platform names. */
  public static final List<String> SUPPORTED_DESTINATIONS =
      List.of("YOUTUBE", "FACEBOOK", "INSTAGRAM");

  public AutomationConfig {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(seriesId, "seriesId");
    Objects.requireNonNull(frequency, "frequency");
    Objects.requireNonNull(timeOfDay, "timeOfDay");
    if (timeOfDay.getSecond() != 0 || timeOfDay.getNano() != 0) {
      throw new IllegalArgumentException("timeOfDay must use minute precision (HH:mm)");
    }
    List<Integer> days = daysOfWeek == null ? List.of() : List.copyOf(daysOfWeek);
    for (Integer day : days) {
      if (day == null || day < 1 || day > 7) {
        throw new IllegalArgumentException(
            "daysOfWeek values must be ISO weekdays 1 (Monday) to 7");
      }
    }
    if (frequency == AutomationFrequency.WEEKLY && days.isEmpty()) {
      throw new IllegalArgumentException("WEEKLY automation needs at least one day of the week");
    }
    days = days.stream().distinct().sorted().toList();
    String zone = requireText(timezone, "timezone");
    try {
      ZoneId.of(zone);
    } catch (RuntimeException exception) {
      throw new IllegalArgumentException("timezone must be a valid IANA zone id");
    }
    Set<String> normalizedDestinations = new LinkedHashSet<>();
    for (String destination : destinations == null ? List.<String>of() : destinations) {
      String value = destination == null ? "" : destination.trim().toUpperCase(Locale.ROOT);
      if (!SUPPORTED_DESTINATIONS.contains(value)) {
        throw new IllegalArgumentException(
            "destinations must be a subset of " + String.join(", ", SUPPORTED_DESTINATIONS));
      }
      normalizedDestinations.add(value);
    }
    Objects.requireNonNull(scriptApproval, "scriptApproval");
    Objects.requireNonNull(videoApproval, "videoApproval");
    Objects.requireNonNull(publishingApproval, "publishingApproval");
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
    daysOfWeek = days;
    timezone = zone;
    destinations = List.copyOf(normalizedDestinations);
    socialAccountIds =
        socialAccountIds == null
            ? List.of()
            : socialAccountIds.stream().filter(Objects::nonNull).distinct().toList();
    budget = budget == null ? Map.of() : Map.copyOf(budget);
  }

  /** True when the scheduler may claim this configuration for its next slot. */
  public boolean isClaimable(Instant now) {
    return enabled && !paused && nextRunAt != null && !nextRunAt.isAfter(now);
  }

  /** Copies the configuration with a new recurrence/approval/destination definition. */
  public AutomationConfig withSchedule(
      AutomationFrequency frequency,
      LocalTime timeOfDay,
      java.util.List<Integer> daysOfWeek,
      String timezone,
      java.util.List<String> destinations,
      boolean autoPublish,
      AutomationApprovalMode scriptApproval,
      AutomationApprovalMode videoApproval,
      AutomationApprovalMode publishingApproval,
      java.util.Map<String, Object> budget,
      Instant updatedAt) {
    return new AutomationConfig(
        id,
        userId,
        seriesId,
        enabled,
        paused,
        frequency,
        timeOfDay,
        daysOfWeek,
        timezone,
        destinations,
        socialAccountIds,
        autoPublish,
        scriptApproval,
        videoApproval,
        publishingApproval,
        budget,
        nextRunAt,
        lastRunAt,
        pauseReason,
        createdBy,
        createdAt,
        updatedAt);
  }

  public AutomationConfig withEnabled(boolean enabled, Instant updatedAt) {
    return copy(enabled, paused, nextRunAt, lastRunAt, pauseReason, updatedAt);
  }

  public AutomationConfig withPaused(boolean paused, String pauseReason, Instant updatedAt) {
    return copy(enabled, paused, nextRunAt, lastRunAt, paused ? pauseReason : null, updatedAt);
  }

  public AutomationConfig withNextRun(Instant nextRunAt, Instant updatedAt) {
    return copy(enabled, paused, nextRunAt, lastRunAt, pauseReason, updatedAt);
  }

  public AutomationConfig withLastRun(Instant lastRunAt, Instant updatedAt) {
    return copy(enabled, paused, nextRunAt, lastRunAt, pauseReason, updatedAt);
  }

  private AutomationConfig copy(
      boolean enabled,
      boolean paused,
      Instant nextRunAt,
      Instant lastRunAt,
      String pauseReason,
      Instant updatedAt) {
    return new AutomationConfig(
        id,
        userId,
        seriesId,
        enabled,
        paused,
        frequency,
        timeOfDay,
        daysOfWeek,
        timezone,
        destinations,
        socialAccountIds,
        autoPublish,
        scriptApproval,
        videoApproval,
        publishingApproval,
        budget,
        nextRunAt,
        lastRunAt,
        pauseReason,
        createdBy,
        createdAt,
        updatedAt);
  }

  private static String requireText(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " is required");
    }
    return value.trim();
  }
}
