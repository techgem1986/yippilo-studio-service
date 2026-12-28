package com.yippilo.studio.api.social;

import static com.yippilo.studio.api.social.SocialDtos.AnalyticsOverviewResponse;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.social.SocialAnalyticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Workspace social analytics endpoints (FR-SOC-014). */
@RestController
@RequestMapping("/api/v1/analytics")
@Tag(name = "Analytics")
public class AnalyticsController {

  private final SocialAnalyticsService analyticsService;
  private final WorkspaceContextResolver contextResolver;

  public AnalyticsController(
      SocialAnalyticsService analyticsService, WorkspaceContextResolver contextResolver) {
    this.analyticsService = analyticsService;
    this.contextResolver = contextResolver;
  }

  @GetMapping("/overview")
  @Operation(summary = "Analytics overview with provider-supported engagement metrics")
  public AnalyticsOverviewResponse overview(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return AnalyticsOverviewResponse.from(
        analyticsService.overview(context.userId(), context.workspaceId()));
  }

  @PostMapping("/engagement/sync")
  @Operation(summary = "Capture fresh engagement snapshots for published posts")
  public AnalyticsOverviewResponse sync(Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    analyticsService.captureSnapshots(context.workspaceId());
    return AnalyticsOverviewResponse.from(
        analyticsService.overview(context.userId(), context.workspaceId()));
  }
}
