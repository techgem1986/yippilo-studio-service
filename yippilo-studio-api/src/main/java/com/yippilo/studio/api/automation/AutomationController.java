package com.yippilo.studio.api.automation;

import static com.yippilo.studio.api.automation.AutomationDtos.AutomationConfigRequest;
import static com.yippilo.studio.api.automation.AutomationDtos.AutomationConfigResponse;
import static com.yippilo.studio.api.automation.AutomationDtos.AutomationRunResponse;
import static com.yippilo.studio.api.automation.AutomationDtos.PauseRequest;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.automation.AutomationConfigService;
import com.yippilo.studio.application.automation.AutomationRunService;
import com.yippilo.studio.domain.automation.AutomationConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Automation configuration, pause/resume and run history endpoints (FR-AUTO-001..012). */
@RestController
@RequestMapping("/api/v1/automation")
@Tag(name = "Automation")
public class AutomationController {

  private final AutomationConfigService configService;
  private final AutomationRunService runService;
  private final WorkspaceContextResolver contextResolver;

  public AutomationController(
      AutomationConfigService configService,
      AutomationRunService runService,
      WorkspaceContextResolver contextResolver) {
    this.configService = configService;
    this.runService = runService;
    this.contextResolver = contextResolver;
  }

  @GetMapping("/configurations")
  @Operation(summary = "List per-series automation configurations")
  public List<AutomationConfigResponse> list(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return configService.list(context.userId(), context.workspaceId()).stream()
        .map(AutomationConfigResponse::from)
        .toList();
  }

  @PostMapping("/configurations")
  @Operation(
      summary = "Create automation for a series (frequency, destinations, approvals, budget)")
  public ResponseEntity<AutomationConfigResponse> create(
      @RequestBody AutomationConfigRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    AutomationConfig created =
        configService.create(context.userId(), context.workspaceId(), body.toCommand());
    return ResponseEntity.created(URI.create("/api/v1/automation/configurations/" + created.id()))
        .body(AutomationConfigResponse.from(created));
  }

  @GetMapping("/configurations/{id}")
  @Operation(summary = "Automation configuration details")
  public AutomationConfigResponse get(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return AutomationConfigResponse.from(
        configService.get(context.userId(), context.workspaceId(), id));
  }

  @PutMapping("/configurations/{id}")
  @Operation(summary = "Update automation configuration")
  public AutomationConfigResponse update(
      @PathVariable UUID id,
      @RequestBody AutomationConfigRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return AutomationConfigResponse.from(
        configService.update(context.userId(), context.workspaceId(), id, body.toCommand()));
  }

  @DeleteMapping("/configurations/{id}")
  @Operation(summary = "Delete automation configuration (ADMIN)")
  public ResponseEntity<Void> delete(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    configService.delete(context.userId(), context.workspaceId(), id);
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/{id}/pause")
  @Operation(summary = "Pause automation for a series")
  public AutomationConfigResponse pause(
      @PathVariable UUID id,
      @RequestBody(required = false) PauseRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return AutomationConfigResponse.from(
        configService.pause(
            context.userId(), context.workspaceId(), id, body == null ? null : body.reason()));
  }

  @PostMapping("/{id}/resume")
  @Operation(summary = "Resume automation for a series")
  public AutomationConfigResponse resume(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return AutomationConfigResponse.from(
        configService.resume(context.userId(), context.workspaceId(), id));
  }

  @PostMapping("/{id}/run")
  @Operation(summary = "Trigger one automation run now (same gates as a scheduled run)")
  public AutomationRunResponse runNow(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return AutomationRunResponse.from(
        runService.runNow(context.userId(), context.workspaceId(), id));
  }

  @GetMapping("/runs")
  @Operation(summary = "Automation run history")
  public List<AutomationRunResponse> runs(
      @RequestParam(required = false) UUID seriesId,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return runService.list(context.userId(), context.workspaceId(), seriesId).stream()
        .map(AutomationRunResponse::from)
        .toList();
  }
}
