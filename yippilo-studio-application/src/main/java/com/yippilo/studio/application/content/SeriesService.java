package com.yippilo.studio.application.content;

import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.content.port.NicheRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.content.ApprovalMode;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.Branding;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.Niche;
import com.yippilo.studio.domain.content.SeriesBudget;
import com.yippilo.studio.domain.content.SeriesSchedule;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Content series and niche management (FR-CONT-001..005). Every operation derives tenant scope from
 * the verified user membership; series deletion requires user ADMIN.
 */
public final class SeriesService {

  /** Validated create-series command from the API layer. */
  public record CreateSeriesCommand(
      String name,
      String nicheName,
      String language,
      String tone,
      String audience,
      Integer targetDurationSeconds,
      String aspectRatio,
      String visualStyle,
      String narrationVoice,
      List<String> backgroundMusic,
      String captionStyle,
      List<String> visualEffects,
      String approvalMode,
      Map<String, Object> schedule,
      Map<String, Object> budget,
      String mode,
      Boolean brandingEnabled,
      String brandName,
      UUID brandLogoAssetId,
      /** Open with the two-second welcome frame instead of story-first; null means story-first. */
      Boolean brandIntroEnabled) {}

  /** Partial update command; null members keep the current value. */
  public record UpdateSeriesCommand(
      String name,
      String language,
      String tone,
      String audience,
      Integer targetDurationSeconds,
      String aspectRatio,
      String visualStyle,
      String narrationVoice,
      List<String> backgroundMusic,
      String captionStyle,
      List<String> visualEffects,
      Boolean automationEnabled,
      String approvalMode,
      Map<String, Object> schedule,
      Map<String, Object> budget,
      Boolean brandingEnabled,
      String brandName,
      UUID brandLogoAssetId,
      /** Open with the two-second welcome frame instead of story-first; null keeps the current. */
      Boolean brandIntroEnabled) {}

  private final ContentSeriesRepository seriesRepository;
  private final NicheRepository nicheRepository;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public SeriesService(
      ContentSeriesRepository seriesRepository,
      NicheRepository nicheRepository,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.seriesRepository = seriesRepository;
    this.nicheRepository = nicheRepository;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<Niche> listNiches(UUID actorUserId, UUID userId) {
    ContentAccess.requireOwner(userId, actorUserId);
    return nicheRepository.listByUser(userId);
  }

  public Niche createNiche(UUID actorUserId, UUID userId, String name, String description) {
    ContentAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    Niche niche;
    try {
      niche = new Niche(idGenerator.nextId(), userId, name, description, now);
    } catch (IllegalArgumentException exception) {
      throw ContentErrors.invalid("INVALID_NICHE", exception);
    }
    return transactions.inTransaction(() -> {
      if (nicheRepository.findByUserAndNameIgnoreCase(userId, niche.name()).isPresent()) {
        throw ApplicationException.conflict(
            "NICHE_NAME_EXISTS", "A niche with that name already exists in this user.");
      }
      nicheRepository.insert(niche);
      audit(
          userId,
          actorUserId,
          "NICHE_CREATED",
          "niche",
          niche.id().toString(),
          Map.of("name", niche.name()));
      return niche;
    });
  }

  public List<ContentSeries> listSeries(UUID actorUserId, UUID userId) {
    return listSeries(actorUserId, userId, "SERIES");
  }

  /**
   * Lists series of one kind. The Series page reads SERIES (the default); ONE_TIME returns the
   * hidden one-off runs and "ALL" returns everything.
   */
  public List<ContentSeries> listSeries(UUID actorUserId, UUID userId, String mode) {
    ContentAccess.requireOwner(userId, actorUserId);
    if ("ALL".equalsIgnoreCase(mode)) {
      return seriesRepository.listByUser(userId);
    }
    com.yippilo.studio.domain.content.SeriesMode parsed =
        mode == null || mode.isBlank()
            ? com.yippilo.studio.domain.content.SeriesMode.SERIES
            : com.yippilo.studio.domain.content.SeriesMode.parse(mode);
    return seriesRepository.listByUserMode(userId, parsed);
  }

  public ContentSeries getSeries(UUID actorUserId, UUID userId, UUID seriesId) {
    ContentAccess.requireOwner(userId, actorUserId);
    return requireSeries(userId, seriesId);
  }

  public ContentSeries createSeries(UUID actorUserId, UUID userId, CreateSeriesCommand command) {
    ContentAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    com.yippilo.studio.domain.content.SeriesMode mode;
    UUID seriesId = idGenerator.nextId();
    try {
      mode = com.yippilo.studio.domain.content.SeriesMode.parse(command.mode());
    } catch (IllegalArgumentException exception) {
      throw ContentErrors.invalid("INVALID_SERIES", exception);
    }
    String name = command.name() == null ? "" : command.name().trim();
    if (name.isEmpty()) {
      name =
          "Quick video "
              + java.time.format.DateTimeFormatter.ofPattern(
                      "dd MMM HH:mm", java.util.Locale.ENGLISH)
                  .format(now.atZone(java.time.ZoneOffset.UTC));
      if (seriesRepository.existsByUserAndName(userId, name, null)) {
        name = name + " " + seriesId.toString().substring(0, 6);
      }
    }
    ContentSeries draft;
    try {
      if (command.targetDurationSeconds() == null) {
        throw new IllegalArgumentException("targetDurationSeconds is required");
      }
      draft =
          new ContentSeries(
              seriesId,
              userId,
              name,
              null,
              command.nicheName(),
              command.language(),
              command.tone(),
              command.audience(),
              command.targetDurationSeconds(),
              AspectRatio.parse(command.aspectRatio()),
              command.visualStyle(),
              command.narrationVoice(),
              command.backgroundMusic(),
              command.captionStyle(),
              command.visualEffects(),
              false,
              ApprovalMode.parse(command.approvalMode()),
              SeriesSchedule.fromMap(command.schedule()),
              SeriesBudget.fromMap(command.budget()),
              now,
              now,
              mode,
              Branding.of(
                  command.brandingEnabled(),
                  command.brandName(),
                  command.brandLogoAssetId(),
                  command.brandIntroEnabled()),
              false);
    } catch (IllegalArgumentException exception) {
      throw ContentErrors.invalid("INVALID_SERIES", exception);
    }
    ContentSeries validated = draft;
    return transactions.inTransaction(() -> {
      if (seriesRepository.existsByUserAndName(userId, validated.name(), null)) {
        throw ApplicationException.conflict(
            "SERIES_NAME_EXISTS", "A series with that name already exists in this user.");
      }
      Niche niche;
      try {
        niche =
            nicheRepository.upsertByName(
                new Niche(idGenerator.nextId(), userId, validated.nicheName(), null, now));
      } catch (IllegalArgumentException exception) {
        throw ContentErrors.invalid("INVALID_SERIES", exception);
      }
      ContentSeries series = validated.withNiche(niche.id(), niche.name());
      seriesRepository.insert(series);
      audit(
          userId,
          actorUserId,
          "SERIES_CREATED",
          "content_series",
          series.id().toString(),
          Map.of("name", series.name(), "niche", niche.name()));
      return series;
    });
  }

  public ContentSeries updateSeries(
      UUID actorUserId, UUID userId, UUID seriesId, UpdateSeriesCommand command) {
    ContentAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      ContentSeries existing =
          seriesRepository
              .findByIdForUpdate(seriesId)
              .filter(candidate -> candidate.userId().equals(userId))
              .orElseThrow(
                  () -> ApplicationException.notFound("SERIES_NOT_FOUND", "Series not found."));
      ContentSeries updated;
      try {
        updated =
            existing.update(
                command.name(),
                command.language(),
                command.tone(),
                command.audience(),
                command.targetDurationSeconds(),
                command.aspectRatio() == null ? null : AspectRatio.parse(command.aspectRatio()),
                command.visualStyle(),
                command.narrationVoice(),
                command.backgroundMusic(),
                command.captionStyle(),
                command.visualEffects(),
                command.automationEnabled(),
                command.approvalMode() == null ? null : ApprovalMode.parse(command.approvalMode()),
                command.schedule() == null ? null : SeriesSchedule.fromMap(command.schedule()),
                command.budget() == null ? null : SeriesBudget.fromMap(command.budget()),
                existing
                    .branding()
                    .with(
                        command.brandingEnabled(),
                        command.brandName(),
                        command.brandLogoAssetId(),
                        command.brandIntroEnabled()),
                now);
      } catch (IllegalArgumentException exception) {
        throw ContentErrors.invalid("INVALID_SERIES", exception);
      }
      if (!updated.name().equals(existing.name())
          && seriesRepository.existsByUserAndName(userId, updated.name(), existing.id())) {
        throw ApplicationException.conflict(
            "SERIES_NAME_EXISTS", "A series with that name already exists in this user.");
      }
      seriesRepository.update(updated);
      audit(
          userId,
          actorUserId,
          "SERIES_UPDATED",
          "content_series",
          seriesId.toString(),
          Map.of("name", updated.name()));
      return updated;
    });
  }

  public void deleteSeries(UUID actorUserId, UUID userId, UUID seriesId) {
    ContentAccess.requireOwner(userId, actorUserId);
    transactions.inTransaction(() -> {
      ContentSeries existing =
          seriesRepository
              .findByIdForUpdate(seriesId)
              .filter(candidate -> candidate.userId().equals(userId))
              .orElseThrow(
                  () -> ApplicationException.notFound("SERIES_NOT_FOUND", "Series not found."));
      seriesRepository.deleteById(seriesId);
      audit(
          userId,
          actorUserId,
          "SERIES_DELETED",
          "content_series",
          seriesId.toString(),
          Map.of("name", existing.name()));
      return null;
    });
  }

  private ContentSeries requireSeries(UUID userId, UUID seriesId) {
    return seriesRepository
        .findById(seriesId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() -> ApplicationException.notFound("SERIES_NOT_FOUND", "Series not found."));
  }

  private void audit(
      UUID userId,
      UUID actorUserId,
      String action,
      String entityType,
      String entityId,
      Map<String, Object> detail) {
    auditPort.record(new AuditEntry(userId, actorUserId, action, entityType, entityId, detail));
  }
}
