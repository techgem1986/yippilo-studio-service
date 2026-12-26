package com.yippilo.studio.application.content;

import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.content.port.NicheRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.application.workspace.port.ProjectRepository;
import com.yippilo.studio.domain.content.ApprovalMode;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.Niche;
import com.yippilo.studio.domain.content.SeriesBudget;
import com.yippilo.studio.domain.content.SeriesSchedule;
import com.yippilo.studio.domain.workspace.Project;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Content series and niche management (FR-CONT-001..005). Every operation derives tenant scope from
 * the verified workspace membership; series deletion requires workspace ADMIN.
 */
public final class SeriesService {

  /** Validated create-series command from the API layer. */
  public record CreateSeriesCommand(
      UUID projectId,
      String name,
      String nicheName,
      String language,
      String tone,
      String audience,
      Integer targetDurationSeconds,
      String aspectRatio,
      String visualStyle,
      String narrationVoice,
      String approvalMode,
      Map<String, Object> schedule,
      Map<String, Object> budget) {}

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
      Boolean automationEnabled,
      String approvalMode,
      Map<String, Object> schedule,
      Map<String, Object> budget) {}

  private final ContentSeriesRepository seriesRepository;
  private final NicheRepository nicheRepository;
  private final ProjectRepository projectRepository;
  private final WorkspaceService workspaceService;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public SeriesService(
      ContentSeriesRepository seriesRepository,
      NicheRepository nicheRepository,
      ProjectRepository projectRepository,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.seriesRepository = seriesRepository;
    this.nicheRepository = nicheRepository;
    this.projectRepository = projectRepository;
    this.workspaceService = workspaceService;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<Niche> listNiches(UUID actorUserId, UUID workspaceId) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    return nicheRepository.listByWorkspace(workspaceId);
  }

  public Niche createNiche(UUID actorUserId, UUID workspaceId, String name, String description) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    Instant now = clock.instant();
    Niche niche;
    try {
      niche = new Niche(idGenerator.nextId(), workspaceId, name, description, now);
    } catch (IllegalArgumentException exception) {
      throw ContentErrors.invalid("INVALID_NICHE", exception);
    }
    return transactions.inTransaction(() -> {
      if (nicheRepository.findByWorkspaceAndNameIgnoreCase(workspaceId, niche.name()).isPresent()) {
        throw ApplicationException.conflict(
            "NICHE_NAME_EXISTS", "A niche with that name already exists in this workspace.");
      }
      nicheRepository.insert(niche);
      audit(
          workspaceId,
          actorUserId,
          "NICHE_CREATED",
          "niche",
          niche.id().toString(),
          Map.of("name", niche.name()));
      return niche;
    });
  }

  public List<ContentSeries> listSeries(UUID actorUserId, UUID workspaceId) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    return seriesRepository.listByWorkspace(workspaceId);
  }

  public ContentSeries getSeries(UUID actorUserId, UUID workspaceId, UUID seriesId) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    return requireSeries(workspaceId, seriesId);
  }

  public ContentSeries createSeries(
      UUID actorUserId, UUID workspaceId, CreateSeriesCommand command) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    if (command.projectId() == null) {
      throw ApplicationException.validation("INVALID_SERIES", "projectId is required.");
    }
    Project project =
        projectRepository
            .findById(command.projectId())
            .orElseThrow(
                () -> ApplicationException.notFound("PROJECT_NOT_FOUND", "Project not found."));
    if (!project.workspaceId().equals(workspaceId)) {
      throw ApplicationException.validation(
          "PROJECT_WORKSPACE_MISMATCH", "Project does not belong to the resolved workspace.");
    }
    Instant now = clock.instant();
    ContentSeries draft;
    try {
      if (command.targetDurationSeconds() == null) {
        throw new IllegalArgumentException("targetDurationSeconds is required");
      }
      draft =
          new ContentSeries(
              idGenerator.nextId(),
              workspaceId,
              project.id(),
              command.name(),
              null,
              command.nicheName(),
              command.language(),
              command.tone(),
              command.audience(),
              command.targetDurationSeconds(),
              AspectRatio.parse(command.aspectRatio()),
              command.visualStyle(),
              command.narrationVoice(),
              false,
              ApprovalMode.parse(command.approvalMode()),
              SeriesSchedule.fromMap(command.schedule()),
              SeriesBudget.fromMap(command.budget()),
              now,
              now);
    } catch (IllegalArgumentException exception) {
      throw ContentErrors.invalid("INVALID_SERIES", exception);
    }
    ContentSeries validated = draft;
    return transactions.inTransaction(() -> {
      if (seriesRepository.existsByWorkspaceAndName(workspaceId, validated.name(), null)) {
        throw ApplicationException.conflict(
            "SERIES_NAME_EXISTS", "A series with that name already exists in this workspace.");
      }
      Niche niche;
      try {
        niche =
            nicheRepository.upsertByName(
                new Niche(idGenerator.nextId(), workspaceId, validated.nicheName(), null, now));
      } catch (IllegalArgumentException exception) {
        throw ContentErrors.invalid("INVALID_SERIES", exception);
      }
      ContentSeries series = validated.withNiche(niche.id(), niche.name());
      seriesRepository.insert(series);
      audit(
          workspaceId,
          actorUserId,
          "SERIES_CREATED",
          "content_series",
          series.id().toString(),
          Map.of("name", series.name(), "niche", niche.name()));
      return series;
    });
  }

  public ContentSeries updateSeries(
      UUID actorUserId, UUID workspaceId, UUID seriesId, UpdateSeriesCommand command) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      ContentSeries existing =
          seriesRepository
              .findByIdForUpdate(seriesId)
              .filter(candidate -> candidate.workspaceId().equals(workspaceId))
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
                command.automationEnabled(),
                command.approvalMode() == null ? null : ApprovalMode.parse(command.approvalMode()),
                command.schedule() == null ? null : SeriesSchedule.fromMap(command.schedule()),
                command.budget() == null ? null : SeriesBudget.fromMap(command.budget()),
                now);
      } catch (IllegalArgumentException exception) {
        throw ContentErrors.invalid("INVALID_SERIES", exception);
      }
      if (!updated.name().equals(existing.name())
          && seriesRepository.existsByWorkspaceAndName(
              workspaceId, updated.name(), existing.id())) {
        throw ApplicationException.conflict(
            "SERIES_NAME_EXISTS", "A series with that name already exists in this workspace.");
      }
      seriesRepository.update(updated);
      audit(
          workspaceId,
          actorUserId,
          "SERIES_UPDATED",
          "content_series",
          seriesId.toString(),
          Map.of("name", updated.name()));
      return updated;
    });
  }

  public void deleteSeries(UUID actorUserId, UUID workspaceId, UUID seriesId) {
    ContentAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    transactions.inTransaction(() -> {
      ContentSeries existing =
          seriesRepository
              .findByIdForUpdate(seriesId)
              .filter(candidate -> candidate.workspaceId().equals(workspaceId))
              .orElseThrow(
                  () -> ApplicationException.notFound("SERIES_NOT_FOUND", "Series not found."));
      seriesRepository.deleteById(seriesId);
      audit(
          workspaceId,
          actorUserId,
          "SERIES_DELETED",
          "content_series",
          seriesId.toString(),
          Map.of("name", existing.name()));
      return null;
    });
  }

  private ContentSeries requireSeries(UUID workspaceId, UUID seriesId) {
    return seriesRepository
        .findById(seriesId)
        .filter(candidate -> candidate.workspaceId().equals(workspaceId))
        .orElseThrow(() -> ApplicationException.notFound("SERIES_NOT_FOUND", "Series not found."));
  }

  private void audit(
      UUID workspaceId,
      UUID actorUserId,
      String action,
      String entityType,
      String entityId,
      Map<String, Object> detail) {
    auditPort.record(
        new AuditEntry(workspaceId, actorUserId, action, entityType, entityId, detail));
  }
}
