package com.yippilo.studio.api.workspace;

import static com.yippilo.studio.api.workspace.WorkspaceDtos.CreateProjectRequest;
import static com.yippilo.studio.api.workspace.WorkspaceDtos.CreateWorkspaceRequest;
import static com.yippilo.studio.api.workspace.WorkspaceDtos.PageResponse;
import static com.yippilo.studio.api.workspace.WorkspaceDtos.ProjectResponse;
import static com.yippilo.studio.api.workspace.WorkspaceDtos.UpdateWorkspaceRequest;
import static com.yippilo.studio.api.workspace.WorkspaceDtos.UpsertMemberRequest;
import static com.yippilo.studio.api.workspace.WorkspaceDtos.WorkspaceMemberResponse;
import static com.yippilo.studio.api.workspace.WorkspaceDtos.WorkspaceResponse;

import com.yippilo.studio.api.identity.CurrentUser;
import com.yippilo.studio.application.workspace.WorkspaceLifecycleService;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.Map;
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

/** Workspace, membership and project endpoints with tenant isolation (FR-WS-001..004). */
@RestController
@RequestMapping("/api/v1/workspaces")
@Tag(name = "Workspaces")
public class WorkspaceController {

  private static final int MAX_PAGE_SIZE = 200;

  private final WorkspaceService workspaceService;
  private final WorkspaceLifecycleService lifecycleService;

  public WorkspaceController(
      WorkspaceService workspaceService, WorkspaceLifecycleService lifecycleService) {
    this.workspaceService = workspaceService;
    this.lifecycleService = lifecycleService;
  }

  @GetMapping
  @Operation(summary = "List workspaces the current user belongs to")
  public PageResponse<WorkspaceResponse> list(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    int safePage = Math.max(0, page);
    int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
    return PageResponse.from(
        workspaceService.listForUser(userId, safePage, safeSize), WorkspaceResponse::from);
  }

  @PostMapping
  @Operation(summary = "Create a workspace")
  public ResponseEntity<WorkspaceResponse> create(
      @Valid @RequestBody CreateWorkspaceRequest body, Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    WorkspaceType type =
        body.workspaceType() == null
            ? WorkspaceType.LOCAL
            : WorkspaceType.valueOf(body.workspaceType());
    Workspace workspace =
        workspaceService.create(userId, body.name(), type, body.timezone(), body.currency());
    return ResponseEntity.created(URI.create("/api/v1/workspaces/" + workspace.id()))
        .body(WorkspaceResponse.from(workspace, UserRole.ADMIN.name()));
  }

  @GetMapping("/{id}")
  @Operation(summary = "Workspace details (membership enforced)")
  public WorkspaceResponse get(@PathVariable UUID id, Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    return WorkspaceResponse.from(workspaceService.get(id, userId));
  }

  @PutMapping("/{id}")
  @Operation(summary = "Update workspace settings (ADMIN only)")
  public WorkspaceResponse update(
      @PathVariable UUID id,
      @Valid @RequestBody UpdateWorkspaceRequest body,
      Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    workspaceService.update(id, userId, body.name(), body.timezone(), body.currency());
    return WorkspaceResponse.from(workspaceService.get(id, userId));
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "Delete a workspace (ADMIN only, requires name confirmation)")
  public ResponseEntity<Void> delete(
      @PathVariable UUID id,
      @RequestParam("confirmName") String confirmName,
      Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    lifecycleService.delete(userId, id, confirmName);
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/{id}/export")
  @Operation(summary = "Export workspace data as a portable, secret-free JSON document")
  public Map<String, Object> export(@PathVariable UUID id, Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    return lifecycleService.export(userId, id);
  }

  @GetMapping("/{id}/members")
  @Operation(summary = "List workspace members and roles")
  public List<WorkspaceMemberResponse> members(
      @PathVariable UUID id, Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    return workspaceService.listMembers(id, userId).stream()
        .map(WorkspaceMemberResponse::from)
        .toList();
  }

  @PostMapping("/{id}/members")
  @Operation(summary = "Add a member or change a role (ADMIN only)")
  public WorkspaceMemberResponse upsertMember(
      @PathVariable UUID id,
      @Valid @RequestBody UpsertMemberRequest body,
      Authentication authentication) {
    UUID actorId = CurrentUser.require(authentication).userId();
    return WorkspaceMemberResponse.from(
        workspaceService.upsertMember(id, actorId, body.email(), UserRole.valueOf(body.role())));
  }

  @GetMapping("/{id}/projects")
  @Operation(summary = "List projects in a workspace")
  public List<ProjectResponse> projects(@PathVariable UUID id, Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    return workspaceService.listProjects(id, userId).stream().map(ProjectResponse::from).toList();
  }

  @PostMapping("/{id}/projects")
  @Operation(summary = "Create a project in a workspace")
  public ResponseEntity<ProjectResponse> createProject(
      @PathVariable UUID id,
      @Valid @RequestBody CreateProjectRequest body,
      Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    ProjectResponse created =
        ProjectResponse.from(workspaceService.createProject(id, userId, body.name()));
    return ResponseEntity.created(URI.create("/api/v1/projects/" + created.id())).body(created);
  }
}
