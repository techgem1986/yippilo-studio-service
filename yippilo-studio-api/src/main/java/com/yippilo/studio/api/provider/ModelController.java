package com.yippilo.studio.api.provider;

import static com.yippilo.studio.api.provider.ProviderDtos.ProviderModelResponse;
import static com.yippilo.studio.api.provider.ProviderDtos.TaskMappingRequest;
import static com.yippilo.studio.api.provider.ProviderDtos.TaskMappingResponse;
import static com.yippilo.studio.api.provider.ProviderDtos.ToggleRequest;

import com.yippilo.studio.api.provider.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.provider.ModelRoutingService;
import com.yippilo.studio.application.provider.ModelRoutingService.TaskMappingCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Provider model catalog and task-to-model routing endpoints (FR-AI-005..009). */
@RestController
@RequestMapping("/api/v1/models")
@Tag(name = "Providers")
public class ModelController {

  private final ModelRoutingService routingService;
  private final WorkspaceContextResolver contextResolver;

  public ModelController(
      ModelRoutingService routingService, WorkspaceContextResolver contextResolver) {
    this.routingService = routingService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List provider models and capabilities")
  public List<ProviderModelResponse> list() {
    return routingService.listModels().stream().map(ProviderModelResponse::from).toList();
  }

  @PatchMapping("/{id}")
  @Operation(summary = "Enable or disable a model")
  public ProviderModelResponse toggle(
      @PathVariable UUID id,
      @Valid @RequestBody ToggleRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ProviderModelResponse.from(
        routingService.setModelEnabled(
            context.userId(), context.workspaceId(), id, body.enabled()));
  }

  @GetMapping("/task-mapping")
  @Operation(summary = "Task-to-model routing with explicit fallback, timeout and retry policies")
  public List<TaskMappingResponse> listTaskMappings(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return routingService.listMappings(context.workspaceId()).stream()
        .map(TaskMappingResponse::from)
        .toList();
  }

  @PutMapping("/task-mapping")
  @Operation(summary = "Configure a task default model and optional explicit fallback")
  public TaskMappingResponse updateTaskMapping(
      @Valid @RequestBody TaskMappingRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return TaskMappingResponse.from(
        routingService.updateMapping(
            context.userId(),
            context.workspaceId(),
            new TaskMappingCommand(
                body.task(),
                body.modelId(),
                body.fallbackModelId(),
                body.timeoutSeconds(),
                body.maxRetries())));
  }
}
