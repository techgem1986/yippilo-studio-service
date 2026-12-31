package com.yippilo.studio.application.automation;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.automation.AutomationApprovalMode;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationFrequency;
import com.yippilo.studio.domain.automation.AutomationSchedule;
import com.yippilo.studio.domain.content.ApprovalMode;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared validation/mapping for automation configuration commands (FR-AUTO-001..008). Invalid
 * schedule, approval or destination input becomes an explicit {@code VALIDATION_FAILED} problem
 * instead of a generic 500.
 */
final class AutomationConfigSupport {

  private AutomationConfigSupport() {}

  static AutomationConfig build(
      UUID id,
      UUID userId,
      UUID seriesId,
      AutomationConfigService.SaveCommand command,
      UUID createdBy,
      Instant createdAt,
      Instant updatedAt,
      AutomationConfig current,
      ApprovalMode seriesApprovalMode) {
    AutomationFrequency frequency =
        AutomationFrequency.parse(command.frequency())
            .orElseThrow(() ->
                ApplicationException.validation(
                    "INVALID_AUTOMATION_FREQUENCY", "frequency must be DAILY or WEEKLY."));
    LocalTime timeOfDay = parseTime(command.timeOfDay());
    // Omitted gates fall back to the configuration being updated, then to the series policy. A
    // FULLY_AUTOMATED series runs without a manual gate; every other policy keeps the safe MANUAL
    // default. Without this an omitted gate silently parked every journey run at the script gate.
    AutomationApprovalMode scriptApproval =
        parseApproval(
            command.scriptApproval(),
            "scriptApproval",
            current == null ? defaultApproval(seriesApprovalMode) : current.scriptApproval());
    AutomationApprovalMode videoApproval =
        parseApproval(
            command.videoApproval(),
            "videoApproval",
            current == null ? defaultApproval(seriesApprovalMode) : current.videoApproval());
    AutomationApprovalMode publishingApproval =
        parseApproval(
            command.publishingApproval(),
            "publishingApproval",
            current == null ? defaultApproval(seriesApprovalMode) : current.publishingApproval());
    boolean enabled =
        command.enabled() != null ? command.enabled() : (current == null || current.enabled());
    boolean autoPublish =
        command.autoPublish() != null
            ? command.autoPublish()
            : (current == null || current.autoPublish());
    boolean paused = current != null && current.paused();
    String pauseReason = current == null ? null : current.pauseReason();
    List<Integer> days = command.daysOfWeek() == null ? List.of() : command.daysOfWeek();
    List<String> destinations = command.destinations() == null ? List.of() : command.destinations();
    List<UUID> socialAccountIds =
        command.socialAccountIds() == null ? List.of() : command.socialAccountIds();
    Map<String, Object> budget = command.budget() == null ? Map.of() : command.budget();
    Instant nextRunAt;
    try {
      nextRunAt =
          enabled && !paused
              ? AutomationSchedule.nextRunAfter(
                  updatedAt, frequency, timeOfDay, days, command.timezone())
              : null;
    } catch (RuntimeException exception) {
      throw ApplicationException.validation(
          "INVALID_AUTOMATION_CONFIG", "timezone must be a valid IANA zone id.");
    }
    try {
      return new AutomationConfig(
          id,
          userId,
          seriesId,
          enabled,
          paused,
          frequency,
          timeOfDay,
          days,
          command.timezone(),
          destinations,
          socialAccountIds,
          autoPublish,
          scriptApproval,
          videoApproval,
          publishingApproval,
          budget,
          nextRunAt,
          current == null ? null : current.lastRunAt(),
          pauseReason,
          createdBy,
          createdAt,
          updatedAt);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_AUTOMATION_CONFIG", exception.getMessage());
    }
  }

  private static LocalTime parseTime(String value) {
    if (value == null || value.isBlank()) {
      throw ApplicationException.validation(
          "INVALID_AUTOMATION_TIME", "timeOfDay is required (HH:mm).");
    }
    try {
      return LocalTime.parse(value.trim());
    } catch (DateTimeParseException exception) {
      throw ApplicationException.validation(
          "INVALID_AUTOMATION_TIME", "timeOfDay must use 24-hour HH:mm format.");
    }
  }

  private static AutomationApprovalMode parseApproval(
      String value, String field, AutomationApprovalMode fallback) {
    if (value == null || value.isBlank()) {
      return fallback;
    }
    return AutomationApprovalMode.parse(value)
        .orElseThrow(() ->
            ApplicationException.validation(
                "INVALID_APPROVAL_MODE", field + " must be MANUAL or AUTOMATIC."));
  }

  /**
   * Series policy → gate default: only an explicitly fully automated series runs without a gate.
   */
  private static AutomationApprovalMode defaultApproval(ApprovalMode seriesApprovalMode) {
    return seriesApprovalMode == ApprovalMode.FULLY_AUTOMATED
        ? AutomationApprovalMode.AUTOMATIC
        : AutomationApprovalMode.MANUAL;
  }
}
