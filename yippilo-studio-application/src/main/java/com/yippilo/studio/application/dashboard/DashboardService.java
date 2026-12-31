package com.yippilo.studio.application.dashboard;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.provider.UsageQueryService;
import com.yippilo.studio.application.provider.port.ProviderRepository;
import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.application.shared.port.AuditQueryPort;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.PublishingStatus;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * User dashboard summary (T069, FR-BILL-006, FR-AI-014, FR-SOC-013): video counts, upcoming
 * publishing, provider health, active automation, AI expenditure (estimated vs provider-reported
 * actual) and the recent activity feed. Every figure comes from persisted user state; nothing is
 * estimated locally.
 */
public final class DashboardService {

  /** Dashboard payload returned by {@code GET /api/v1/dashboard/summary}. */
  public record Summary(
      int totalVideos,
      int generatedVideos,
      int publishedVideos,
      List<PublishingJob> upcomingPublishing,
      List<Provider> providerHealth,
      int automationActive,
      Map<String, Object> aiExpenditure,
      List<AuditQueryPort.ActivityEntry> recentActivity) {}

  private static final int UPCOMING_LIMIT = 5;
  private static final int ACTIVITY_LIMIT = 10;

  private final VideoProjectRepository projectRepository;
  private final PublishingJobRepository publishingJobRepository;
  private final ProviderRepository providerRepository;
  private final AutomationConfigRepository automationConfigRepository;
  private final UsageQueryService usageQueryService;
  private final AuditQueryPort auditQueryPort;

  public DashboardService(
      VideoProjectRepository projectRepository,
      PublishingJobRepository publishingJobRepository,
      ProviderRepository providerRepository,
      AutomationConfigRepository automationConfigRepository,
      UsageQueryService usageQueryService,
      AuditQueryPort auditQueryPort) {
    this.projectRepository = projectRepository;
    this.publishingJobRepository = publishingJobRepository;
    this.providerRepository = providerRepository;
    this.automationConfigRepository = automationConfigRepository;
    this.usageQueryService = usageQueryService;
    this.auditQueryPort = auditQueryPort;
  }

  /** Recent user activity feed (newest first, membership-scoped). */
  public List<AuditQueryPort.ActivityEntry> activity(UUID actorUserId, UUID userId) {
    OwnerGuard.requireOwner(userId, actorUserId);
    return auditQueryPort.recent(userId, 50);
  }

  public Summary summary(UUID actorUserId, UUID userId) {
    OwnerGuard.requireOwner(userId, actorUserId);
    List<VideoProject> projects = projectRepository.listByUser(userId);
    int generated =
        (int)
            projects.stream()
                .filter(project -> project.productionStatus() != VideoProductionStatus.DRAFT)
                .count();
    int published =
        publishingJobRepository.countByUserAndStatus(userId, PublishingStatus.PUBLISHED);

    List<PublishingJob> upcoming = new ArrayList<>();
    for (String status : List.of("SCHEDULED", "APPROVAL_REQUIRED")) {
      for (PublishingJob job :
          publishingJobRepository.listByUser(userId, status, 0, UPCOMING_LIMIT).items()) {
        if (upcoming.size() < UPCOMING_LIMIT) {
          upcoming.add(job);
        }
      }
    }

    List<Provider> providers = providerRepository.findAll();
    int automationActive =
        (int)
            automationConfigRepository.listByUser(userId).stream()
                .filter(config -> config.enabled() && !config.paused())
                .count();

    UsageQueryService.UsageSummary usage =
        usageQueryService.summary(actorUserId, userId, null, null);
    Map<String, Object> expenditure = new LinkedHashMap<>();
    expenditure.put("requests", usage.requests());
    expenditure.put("inputTokens", usage.inputTokens());
    expenditure.put("outputTokens", usage.outputTokens());
    expenditure.put("estimatedCostUsd", usage.estimatedCostUsd());
    expenditure.put("actualCostUsd", usage.actualCostUsd());
    expenditure.put(
        "costBasis", usage.actualCostUsd() == null ? "ESTIMATED" : "ACTUAL_AND_ESTIMATED");

    return new Summary(
        projects.size(),
        generated,
        published,
        upcoming,
        providers,
        automationActive,
        expenditure,
        auditQueryPort.recent(userId, ACTIVITY_LIMIT));
  }
}
