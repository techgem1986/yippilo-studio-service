package com.yippilo.studio.application.automation;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.content.SeriesService;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationSchedule;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.SeriesMode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Automation configuration use cases (FR-AUTO-001..008): per-series schedule with timezone,
 * destinations, approval gates and budget, plus pause/resume. Every change recomputes the next
 * scheduled slot from the current clock so the scheduler never works from a stale slot.
 */
public final class AutomationConfigService {

  /** Validated input for creating or updating an automation configuration. */
  public record SaveCommand(
      UUID seriesId,
      Boolean enabled,
      String frequency,
      String timeOfDay,
      List<Integer> daysOfWeek,
      String timezone,
      List<String> destinations,
      List<UUID> socialAccountIds,
      Boolean autoPublish,
      String scriptApproval,
      String videoApproval,
      String publishingApproval,
      Map<String, Object> budget) {}

  private final AutomationConfigRepository configRepository;
  private final SeriesService seriesService;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public AutomationConfigService(
      AutomationConfigRepository configRepository,
      SeriesService seriesService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.configRepository = configRepository;
    this.seriesService = seriesService;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<AutomationConfig> list(UUID actorUserId, UUID userId) {
    requireMember(userId, actorUserId);
    return configRepository.listByUser(userId);
  }

  public AutomationConfig get(UUID actorUserId, UUID userId, UUID configId) {
    requireMember(userId, actorUserId);
    return requireConfig(configId, userId);
  }

  /** Creates the single automation configuration of a series (FR-AUTO-001). */
  public AutomationConfig create(UUID actorUserId, UUID userId, SaveCommand command) {
    requireMember(userId, actorUserId);
    if (command.seriesId() == null) {
      throw ApplicationException.validation("INVALID_SERIES", "seriesId is required.");
    }
    ContentSeries series = seriesService.getSeries(actorUserId, userId, command.seriesId());
    if (configRepository.findBySeries(series.id()).isPresent()) {
      throw ApplicationException.conflict(
          "AUTOMATION_EXISTS_FOR_SERIES",
          "This series already has an automation configuration; update or delete it instead.");
    }
    Instant now = clock.instant();
    AutomationConfig config =
        AutomationConfigSupport.build(
            idGenerator.nextId(),
            userId,
            series.id(),
            command,
            actorUserId,
            now,
            now,
            null,
            series.approvalMode());
    if (series.mode() == SeriesMode.ONE_TIME) {
      config = config.withNextRun(null, now);
    }
    AutomationConfig newConfig = config;
    return transactions.inTransaction(() -> {
      AutomationConfig stored = configRepository.insert(newConfig);
      audit(userId, actorUserId, "AUTOMATION_CREATED", stored);
      return stored;
    });
  }

  /** Updates schedule, destinations, approvals, budget and enabled flag (FR-AUTO-004..007). */
  public AutomationConfig update(
      UUID actorUserId, UUID userId, UUID configId, SaveCommand command) {
    requireMember(userId, actorUserId);
    return transactions.inTransaction(() -> {
      AutomationConfig current = requireConfig(configId, userId);
      Instant now = clock.instant();
      ContentSeries series = seriesService.getSeries(actorUserId, userId, current.seriesId());
      AutomationConfig next =
          AutomationConfigSupport.build(
              current.id(),
              userId,
              current.seriesId(),
              command,
              current.createdBy(),
              current.createdAt(),
              now,
              current,
              // The current configuration already carries the gates, so the series policy is not
              // needed to fill in omitted fields on update.
              null);
      if (series.mode() == SeriesMode.ONE_TIME) {
        next = next.withNextRun(null, now);
      }
      AutomationConfig stored = configRepository.update(next);
      audit(userId, actorUserId, "AUTOMATION_UPDATED", stored);
      return stored;
    });
  }

  /** Pauses automation for a series; a paused configuration is never claimed by the scheduler. */
  public AutomationConfig pause(UUID actorUserId, UUID userId, UUID configId, String reason) {
    requireMember(userId, actorUserId);
    return transactions.inTransaction(() -> {
      AutomationConfig current = requireConfig(configId, userId);
      String pauseReason =
          reason == null || reason.isBlank() ? "Paused by an operator." : reason.trim();
      if (pauseReason.length() > 500) {
        throw ApplicationException.validation(
            "INVALID_PAUSE_REASON", "reason must be at most 500 characters.");
      }
      AutomationConfig stored =
          configRepository.update(current.withPaused(true, pauseReason, clock.instant()));
      audit(userId, actorUserId, "AUTOMATION_PAUSED", stored);
      return stored;
    });
  }

  /** Resumes automation and recomputes the next slot from now (missed slots are not backfilled). */
  public AutomationConfig resume(UUID actorUserId, UUID userId, UUID configId) {
    requireMember(userId, actorUserId);
    return transactions.inTransaction(() -> {
      AutomationConfig current = requireConfig(configId, userId);
      Instant now = clock.instant();
      ContentSeries series = seriesService.getSeries(actorUserId, userId, current.seriesId());
      Instant next =
          series.mode() == SeriesMode.ONE_TIME ? null : AutomationSchedule.nextRunAfter(current, now);
      AutomationConfig stored =
          configRepository.update(
              current.withPaused(false, null, now).withEnabled(true, now).withNextRun(next, now));
      audit(userId, actorUserId, "AUTOMATION_RESUMED", stored);
      return stored;
    });
  }

  /** Deletes the automation configuration of a series (user administrators only). */
  public void delete(UUID actorUserId, UUID userId, UUID configId) {
    requireOwnerScope(userId, actorUserId);
    transactions.inTransaction(() -> {
      AutomationConfig current = requireConfig(configId, userId);
      configRepository.delete(current.id());
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "AUTOMATION_DELETED",
              "automation_config",
              current.id().toString(),
              Map.of("seriesId", current.seriesId().toString())));
    });
  }

  private AutomationConfig requireConfig(UUID configId, UUID userId) {
    return configRepository
        .findById(configId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() ->
            ApplicationException.notFound(
                "AUTOMATION_CONFIG_NOT_FOUND", "Automation configuration not found."));
  }

  private void requireMember(UUID userId, UUID actorUserId) {
    OwnerGuard.requireOwner(userId, actorUserId);
  }

  private void requireOwnerScope(UUID userId, UUID actorUserId) {
    OwnerGuard.requireOwner(userId, actorUserId);
  }

  private void audit(UUID userId, UUID actorUserId, String event, AutomationConfig config) {
    auditPort.record(
        new AuditEntry(
            userId,
            actorUserId,
            event,
            "automation_config",
            config.id().toString(),
            Map.of(
                "seriesId", config.seriesId().toString(),
                "enabled", config.enabled(),
                "paused", config.paused(),
                "frequency", config.frequency().name())));
  }
}
