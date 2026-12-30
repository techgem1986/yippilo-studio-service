package com.yippilo.studio.api.content;

import static com.yippilo.studio.api.content.ContentDtos.GenerateScriptRequest;
import static com.yippilo.studio.api.content.ContentDtos.HookResponse;
import static com.yippilo.studio.api.content.ContentDtos.PlatformMetadataResponse;
import static com.yippilo.studio.api.content.ContentDtos.SaveVersionRequest;
import static com.yippilo.studio.api.content.ContentDtos.ScriptResponse;
import static com.yippilo.studio.api.content.ContentDtos.ScriptVersionResponse;
import static com.yippilo.studio.api.content.ContentDtos.UpdateScriptRequest;
import static com.yippilo.studio.api.jobs.JobDtos.JobResponse;

import com.yippilo.studio.api.web.RequestCorrelationFilter;
import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.content.ScriptService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Script generation, editing, versioning, approval and metadata endpoints (FR-CONT-008..012). */
@RestController
@RequestMapping("/api/v1/scripts")
@Tag(name = "Content")
public class ScriptController {

  private final ScriptService scriptService;
  private final WorkspaceContextResolver contextResolver;

  public ScriptController(ScriptService scriptService, WorkspaceContextResolver contextResolver) {
    this.scriptService = scriptService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List scripts")
  public List<ScriptResponse> list(
      @RequestParam(required = false) UUID seriesId,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return scriptService.list(context.userId(), context.workspaceId(), seriesId).stream()
        .map(ScriptResponse::from)
        .toList();
  }

  @PostMapping("/generate")
  @Operation(summary = "Generate a structured script from a topic")
  public ResponseEntity<JobResponse> generate(
      @Valid @RequestBody GenerateScriptRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(
            JobResponse.from(
                scriptService.enqueueGenerate(
                    context.userId(),
                    context.workspaceId(),
                    body.topicId(),
                    body.idempotencyKey(),
                    RequestCorrelationFilter.from(request))));
  }

  @GetMapping("/{id}")
  @Operation(summary = "Script with derived scenes and version history")
  public ScriptResponse get(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ScriptResponse.from(scriptService.get(context.userId(), context.workspaceId(), id));
  }

  @PutMapping("/{id}")
  @Operation(summary = "Edit script body and recompute scenes/word count")
  public ScriptResponse update(
      @PathVariable UUID id,
      @Valid @RequestBody UpdateScriptRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ScriptResponse.from(
        scriptService.update(context.userId(), context.workspaceId(), id, body.body()));
  }

  @GetMapping("/{id}/versions")
  @Operation(summary = "Immutable script versions")
  public List<ScriptVersionResponse> versions(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return scriptService.listVersions(context.userId(), context.workspaceId(), id).stream()
        .map(ScriptVersionResponse::from)
        .toList();
  }

  @PostMapping("/{id}/versions")
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(summary = "Snapshot the current script as a new immutable version")
  public ScriptVersionResponse saveVersion(
      @PathVariable UUID id,
      @Valid @RequestBody SaveVersionRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ScriptVersionResponse.from(
        scriptService.saveVersion(context.userId(), context.workspaceId(), id, body.note()));
  }

  @PostMapping("/{id}/rewrite")
  @Operation(summary = "Rewrite the script with the configured text model")
  public ScriptResponse rewrite(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ScriptResponse.from(
        scriptService.rewrite(
            context.userId(), context.workspaceId(), id, RequestCorrelationFilter.from(request)));
  }

  @PostMapping("/{id}/hook")
  @Operation(summary = "Generate an alternative hook")
  public HookResponse hook(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return new HookResponse(
        scriptService.hook(
            context.userId(), context.workspaceId(), id, RequestCorrelationFilter.from(request)));
  }

  @PostMapping("/{id}/approve")
  @Operation(summary = "Approve a script (gates video project creation)")
  public ScriptResponse approve(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ScriptResponse.from(scriptService.approve(context.userId(), context.workspaceId(), id));
  }

  @PostMapping("/{id}/reject")
  @Operation(summary = "Reject a script")
  public ScriptResponse reject(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ScriptResponse.from(scriptService.reject(context.userId(), context.workspaceId(), id));
  }

  @PostMapping("/{id}/metadata")
  @Operation(summary = "Generate platform-specific publishing metadata")
  public PlatformMetadataResponse metadata(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return PlatformMetadataResponse.from(
        scriptService.metadata(
            context.userId(), context.workspaceId(), id, RequestCorrelationFilter.from(request)));
  }
}
