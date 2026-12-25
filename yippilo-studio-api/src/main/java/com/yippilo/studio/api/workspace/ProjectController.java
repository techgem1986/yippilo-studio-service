package com.yippilo.studio.api.workspace;

import static com.yippilo.studio.api.workspace.WorkspaceDtos.ProjectResponse;
import static com.yippilo.studio.api.workspace.WorkspaceDtos.RenameRequest;

import com.yippilo.studio.api.identity.CurrentUser;
import com.yippilo.studio.application.workspace.WorkspaceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Project detail endpoints; ownership is verified through workspace membership. */
@RestController
@RequestMapping("/api/v1/projects")
@Tag(name = "Workspaces")
public class ProjectController {

  private final WorkspaceService workspaceService;

  public ProjectController(WorkspaceService workspaceService) {
    this.workspaceService = workspaceService;
  }

  @GetMapping("/{id}")
  @Operation(summary = "Project details")
  public ProjectResponse get(@PathVariable UUID id, Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    return ProjectResponse.from(workspaceService.getProject(id, userId));
  }

  @PutMapping("/{id}")
  @Operation(summary = "Rename a project")
  public ProjectResponse rename(
      @PathVariable UUID id,
      @Valid @RequestBody RenameRequest body,
      Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    return ProjectResponse.from(workspaceService.renameProject(id, userId, body.name()));
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "Delete a project (requires name confirmation)")
  public ResponseEntity<Void> delete(
      @PathVariable UUID id,
      @RequestParam("confirmName") String confirmName,
      Authentication authentication) {
    UUID userId = CurrentUser.require(authentication).userId();
    workspaceService.deleteProject(id, userId, confirmName);
    return ResponseEntity.noContent().build();
  }
}
