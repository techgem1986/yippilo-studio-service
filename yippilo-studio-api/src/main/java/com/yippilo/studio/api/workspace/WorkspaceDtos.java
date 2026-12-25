package com.yippilo.studio.api.workspace;

import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.workspace.Project;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceMemberView;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Request/response DTOs for workspaces, members and projects. */
public final class WorkspaceDtos {

  private WorkspaceDtos() {}

  public record PageResponse<T>(List<T> items, int page, int size, long totalElements) {

    public static <S, T> PageResponse<T> from(PageResult<S> page, Function<S, T> mapper) {
      return new PageResponse<>(
          page.items().stream().map(mapper).toList(),
          page.page(),
          page.size(),
          page.totalElements());
    }
  }

  public record WorkspaceResponse(
      UUID id,
      String name,
      String workspaceType,
      UUID ownerId,
      String timezone,
      String currency,
      String role,
      Instant createdAt) {

    public static WorkspaceResponse from(Workspace workspace, String role) {
      return new WorkspaceResponse(
          workspace.id(),
          workspace.name(),
          workspace.type().name(),
          workspace.ownerId(),
          workspace.timezone(),
          workspace.currency(),
          role,
          workspace.createdAt());
    }

    public static WorkspaceResponse from(WorkspaceView view) {
      return from(view.workspace(), view.role().name());
    }
  }

  public record CreateWorkspaceRequest(
      @NotBlank @Size(max = 160) String name,
      @Pattern(regexp = "LOCAL|TEAM") String workspaceType,
      @Size(max = 64) String timezone,
      @Pattern(regexp = "[A-Za-z]{3}") String currency) {}

  public record UpdateWorkspaceRequest(
      @Size(min = 1, max = 160) String name,
      @Size(max = 64) String timezone,
      @Pattern(regexp = "[A-Za-z]{3}") String currency) {}

  public record RenameRequest(@NotBlank @Size(max = 160) String name) {}

  public record WorkspaceMemberResponse(
      UUID userId, String email, String displayName, String role, String status) {

    public static WorkspaceMemberResponse from(WorkspaceMemberView view) {
      return new WorkspaceMemberResponse(
          view.userId(), view.email(), view.displayName(), view.role().name(), view.status());
    }
  }

  public record UpsertMemberRequest(
      @NotBlank @Email @Size(max = 320) String email,
      @NotBlank @Pattern(regexp = "ADMIN|MEMBER") String role) {}

  public record ProjectResponse(UUID id, UUID workspaceId, String name, Instant createdAt) {

    public static ProjectResponse from(Project project) {
      return new ProjectResponse(
          project.id(), project.workspaceId(), project.name(), project.createdAt());
    }
  }

  public record CreateProjectRequest(@NotBlank @Size(max = 160) String name) {}
}
