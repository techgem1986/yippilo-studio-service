package com.yippilo.studio.api.dashboard;

import com.yippilo.studio.api.provider.ProviderDtos.ProviderResponse;
import com.yippilo.studio.api.social.PublishingDtos.PublishingJobResponse;
import com.yippilo.studio.application.dashboard.DashboardService;
import com.yippilo.studio.application.shared.port.AuditQueryPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Dashboard and activity DTOs (OpenAPI DashboardSummary, ActivityEvent). */
public final class DashboardDtos {

  private DashboardDtos() {}

  public record ActivityEventResponse(UUID id, Instant at, String kind, String message) {

    public static ActivityEventResponse from(AuditQueryPort.ActivityEntry entry) {
      return new ActivityEventResponse(entry.id(), entry.at(), entry.kind(), entry.message());
    }
  }

  public record DashboardSummaryResponse(
      int totalVideos,
      int generatedVideos,
      int publishedVideos,
      List<PublishingJobResponse> upcomingPublishing,
      List<ProviderResponse> providerHealth,
      int automationActive,
      Map<String, Object> aiExpenditure,
      List<ActivityEventResponse> recentActivity) {

    public static DashboardSummaryResponse from(DashboardService.Summary summary) {
      return new DashboardSummaryResponse(
          summary.totalVideos(),
          summary.generatedVideos(),
          summary.publishedVideos(),
          summary.upcomingPublishing().stream().map(PublishingJobResponse::from).toList(),
          summary.providerHealth().stream().map(ProviderResponse::from).toList(),
          summary.automationActive(),
          summary.aiExpenditure(),
          summary.recentActivity().stream().map(ActivityEventResponse::from).toList());
    }
  }
}
