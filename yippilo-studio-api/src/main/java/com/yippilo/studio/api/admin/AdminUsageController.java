package com.yippilo.studio.api.admin;

import com.yippilo.studio.api.admin.AdminUsageDtos.OverviewResponse;
import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.analytics.AdminUsageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin Usage Dashboard (persona 2): usage, spend and ROI across all user accounts. */
@RestController
@RequestMapping("/api/v1/admin/usage")
@Tag(name = "Admin")
public class AdminUsageController {

  private final AdminUsageService usageService;
  private final UserContextResolver contextResolver;

  public AdminUsageController(AdminUsageService usageService, UserContextResolver contextResolver) {
    this.usageService = usageService;
    this.contextResolver = contextResolver;
  }

  @GetMapping("/overview")
  @Operation(
      summary =
          "Platform usage overview: videos created vs published, total usage, total spend with a"
              + " time-range filter, average cost per video and API-wise consumption")
  public OverviewResponse overview(
      @RequestParam(required = false) String range,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
          Instant from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
          Instant to,
      @RequestParam(required = false) String bucket,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return OverviewResponse.from(usageService.overview(context.userId(), from, to, range, bucket));
  }
}
