package com.yippilo.studio.api.automation;

import com.yippilo.studio.application.automation.AutomationConfigService;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationRun;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request/response DTOs for automation configurations and runs (OpenAPI Automation). */
public final class AutomationDtos {

  private AutomationDtos() {}

  public record AutomationConfigResponse(
      UUID id,
      UUID userId,
      UUID seriesId,
      boolean enabled,
      boolean paused,
      String frequency,
      String timeOfDay,
      List<Integer> daysOfWeek,
      String timezone,
      List<String> destinations,
      List<UUID> socialAccountIds,
      boolean autoPublish,
      String scriptApproval,
      String videoApproval,
      String publishingApproval,
      Map<String, Object> budget,
      Instant nextRunAt,
      Instant lastRunAt,
      String pauseReason,
      Instant createdAt,
      Instant updatedAt) {

    public static AutomationConfigResponse from(AutomationConfig config) {
      return new AutomationConfigResponse(
          config.id(),
          config.userId(),
          config.seriesId(),
          config.enabled(),
          config.paused(),
          config.frequency().name(),
          config.timeOfDay().toString(),
          config.daysOfWeek(),
          config.timezone(),
          config.destinations(),
          config.socialAccountIds(),
          config.autoPublish(),
          config.scriptApproval().name(),
          config.videoApproval().name(),
          config.publishingApproval().name(),
          config.budget(),
          config.nextRunAt(),
          config.lastRunAt(),
          config.pauseReason(),
          config.createdAt(),
          config.updatedAt());
    }
  }

  public record AutomationConfigRequest(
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
      Map<String, Object> budget) {

    public AutomationConfigService.SaveCommand toCommand() {
      return new AutomationConfigService.SaveCommand(
          seriesId,
          enabled,
          frequency,
          timeOfDay,
          daysOfWeek,
          timezone,
          destinations,
          socialAccountIds,
          autoPublish,
          scriptApproval,
          videoApproval,
          publishingApproval,
          budget);
    }
  }

  public record AutomationRunResponse(
      UUID id,
      UUID configId,
      UUID seriesId,
      Instant scheduledFor,
      Instant startedAt,
      String trigger,
      String outcome,
      String stage,
      UUID producedScriptId,
      UUID producedVideoId,
      String note,
      Instant finishedAt) {

    public static AutomationRunResponse from(AutomationRun run) {
      return new AutomationRunResponse(
          run.id(),
          run.configId(),
          run.seriesId(),
          run.scheduledFor(),
          run.startedAt(),
          run.trigger(),
          run.outcome().name(),
          run.stage().name(),
          run.producedScriptId(),
          run.producedVideoId(),
          run.note(),
          run.finishedAt());
    }
  }

  public record PauseRequest(String reason) {}
}
