package com.yippilo.studio.api.provider;

import static com.yippilo.studio.api.provider.ProviderDtos.CapabilitiesRequest;
import static com.yippilo.studio.api.provider.ProviderDtos.ProviderModelResponse;
import static com.yippilo.studio.api.provider.ProviderDtos.TaskMappingRequest;
import static com.yippilo.studio.api.provider.ProviderDtos.TaskMappingResponse;
import static com.yippilo.studio.api.provider.ProviderDtos.ToggleRequest;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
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
  private final UserContextResolver contextResolver;

  public ModelController(ModelRoutingService routingService, UserContextResolver contextResolver) {
    this.routingService = routingService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List provider models discovered in the user")
  public List<ProviderModelResponse> list(
      Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return routingService.listModels(context.userId(), context.userId()).stream()
        .map(ProviderModelResponse::from)
        .toList();
  }

  @PatchMapping("/{id}")
  @Operation(summary = "Enable or disable a model")
  public ProviderModelResponse toggle(
      @PathVariable UUID id,
      @Valid @RequestBody ToggleRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return ProviderModelResponse.from(
        routingService.setModelEnabled(context.userId(), context.userId(), id, body.enabled()));
  }

  @PutMapping("/{id}/capabilities")
  @Operation(
      summary = "Override a model's capabilities (must be supported by the provider adapter)")
  public ProviderModelResponse setCapabilities(
      @PathVariable UUID id,
      @Valid @RequestBody CapabilitiesRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    java.util.List<com.yippilo.studio.domain.provider.Capability> capabilities =
        new java.util.ArrayList<>();
    for (String raw : body.capabilities()) {
      try {
        capabilities.add(
            com.yippilo.studio.domain.provider.Capability.valueOf(
                raw.trim().toUpperCase(java.util.Locale.ROOT)));
      } catch (RuntimeException exception) {
        throw com.yippilo.studio.application.shared.ApplicationException.validation(
            "INVALID_CAPABILITY", "Unknown capability: " + raw);
      }
    }
    return ProviderModelResponse.from(
        routingService.setModelCapabilities(context.userId(), context.userId(), id, capabilities));
  }

  @PutMapping("/{id}/pricing")
  @Operation(summary = "Set the USD prices used to estimate a model's cost; empty restores defaults")
  public ProviderModelResponse setPricing(
      @PathVariable UUID id,
      @RequestBody java.util.Map<String, java.math.BigDecimal> prices,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return ProviderModelResponse.from(
        routingService.setModelPricing(context.userId(), context.userId(), id, prices));
  }

  @GetMapping("/task-mapping")
  @Operation(summary = "Task-to-model routing with explicit fallback, timeout and retry policies")
  public List<TaskMappingResponse> listTaskMappings(
      Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return routingService.listMappings(context.userId()).stream()
        .map(TaskMappingResponse::from)
        .toList();
  }

  @PutMapping("/task-mapping")
  @Operation(summary = "Configure a task default model and optional explicit fallback")
  public TaskMappingResponse updateTaskMapping(
      @Valid @RequestBody TaskMappingRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return TaskMappingResponse.from(
        routingService.updateMapping(
            context.userId(),
            context.userId(),
            new TaskMappingCommand(
                body.task(),
                body.modelId(),
                body.fallbackModelId(),
                body.timeoutSeconds(),
                body.maxRetries())));
  }
}
