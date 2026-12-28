package com.yippilo.studio.application.automation;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationRun;
import java.util.List;
import java.util.UUID;

/** Automation run history queries and manual triggers (FR-AUTO-001, FR-AUTO-011). */
public final class AutomationRunService {

  private static final int MAX_LISTED = 100;

  private final AutomationConfigRepository configRepository;
  private final AutomationRunRepository runRepository;
  private final AutomationSchedulerService schedulerService;
  private final WorkspaceService workspaceService;

  public AutomationRunService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationSchedulerService schedulerService,
      WorkspaceService workspaceService) {
    this.configRepository = configRepository;
    this.runRepository = runRepository;
    this.schedulerService = schedulerService;
    this.workspaceService = workspaceService;
  }

  /** Newest-first run history for a workspace, optionally narrowed to one series. */
  public List<AutomationRun> list(UUID actorUserId, UUID workspaceId, UUID seriesId) {
    workspaceService.get(workspaceId, actorUserId);
    return runRepository.listByWorkspace(workspaceId, seriesId, MAX_LISTED);
  }

  /**
   * Triggers one run now for a configuration whose automation is enabled and not paused. The same
   * approval, budget and authorization boundaries apply as for a scheduled run.
   */
  public AutomationRun runNow(UUID actorUserId, UUID workspaceId, UUID configId) {
    workspaceService.get(workspaceId, actorUserId);
    AutomationConfig config =
        configRepository
            .findById(configId)
            .filter(candidate -> candidate.workspaceId().equals(workspaceId))
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "AUTOMATION_CONFIG_NOT_FOUND", "Automation configuration not found."));
    if (!config.enabled()) {
      throw ApplicationException.conflict(
          "AUTOMATION_DISABLED", "Enable the automation before running it.");
    }
    if (config.paused()) {
      throw ApplicationException.conflict(
          "AUTOMATION_PAUSED", "Resume the automation before running it.");
    }
    return schedulerService.runNow(config, "MANUAL");
  }
}
