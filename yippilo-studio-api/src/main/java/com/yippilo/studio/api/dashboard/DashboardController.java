package com.yippilo.studio.api.dashboard;

import static com.yippilo.studio.api.dashboard.DashboardDtos.ActivityEventResponse;
import static com.yippilo.studio.api.dashboard.DashboardDtos.DashboardSummaryResponse;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.dashboard.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Dashboard summary and workspace activity feed (T069). */
@RestController
@Tag(name = "Analytics")
public class DashboardController {

  private final DashboardService dashboardService;
  private final WorkspaceContextResolver contextResolver;

  public DashboardController(
      DashboardService dashboardService, WorkspaceContextResolver contextResolver) {
    this.dashboardService = dashboardService;
    this.contextResolver = contextResolver;
  }

  @GetMapping("/api/v1/dashboard/summary")
  @Operation(summary = "Dashboard KPIs, provider health, automation status and recent activity")
  public DashboardSummaryResponse summary(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return DashboardSummaryResponse.from(
        dashboardService.summary(context.userId(), context.workspaceId()));
  }

  @GetMapping("/api/v1/activity")
  @Operation(summary = "Recent workspace activity feed")
  public List<ActivityEventResponse> activity(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return dashboardService.activity(context.userId(), context.workspaceId()).stream()
        .map(ActivityEventResponse::from)
        .toList();
  }
}
