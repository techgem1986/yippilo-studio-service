package com.yippilo.studio.application.workspace;

import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.port.MembershipRepository;
import com.yippilo.studio.application.workspace.port.ProjectRepository;
import com.yippilo.studio.application.workspace.port.WorkspaceProvisioner;
import com.yippilo.studio.application.workspace.port.WorkspaceRepository;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.workspace.Project;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceMember;
import com.yippilo.studio.domain.workspace.WorkspaceMemberView;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Workspace, membership/role and project use cases. Tenant scope always derives from the
 * authenticated principal; every operation verifies membership before touching data
 * (FR-WS-001..004).
 */
public final class WorkspaceService {

  private final WorkspaceRepository workspaceRepository;
  private final MembershipRepository membershipRepository;
  private final ProjectRepository projectRepository;
  private final UserRepository userRepository;
  private final List<WorkspaceProvisioner> provisioners;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public WorkspaceService(
      WorkspaceRepository workspaceRepository,
      MembershipRepository membershipRepository,
      ProjectRepository projectRepository,
      UserRepository userRepository,
      List<WorkspaceProvisioner> provisioners,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.workspaceRepository = workspaceRepository;
    this.membershipRepository = membershipRepository;
    this.projectRepository = projectRepository;
    this.userRepository = userRepository;
    this.provisioners = List.copyOf(provisioners);
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public PageResult<WorkspaceView> listForUser(UUID userId, int page, int size) {
    return workspaceRepository.findForUser(userId, page, size);
  }

  public WorkspaceView get(UUID workspaceId, UUID userId) {
    Workspace workspace = requireWorkspace(workspaceId);
    WorkspaceMember member = requireMember(workspaceId, userId);
    return new WorkspaceView(workspace, member.role());
  }

  public Workspace create(
      UUID userId, String name, WorkspaceType type, String timezone, String currency) {
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      Workspace workspace =
          new Workspace(
              idGenerator.nextId(),
              name,
              type == null ? WorkspaceType.LOCAL : type,
              userId,
              timezone == null || timezone.isBlank() ? "UTC" : timezone,
              currency == null || currency.isBlank() ? "USD" : currency,
              now);
      workspaceRepository.insert(workspace);
      membershipRepository.upsert(
          new WorkspaceMember(workspace.id(), userId, UserRole.ADMIN, "ACTIVE", now));
      projectRepository.insert(new Project(idGenerator.nextId(), workspace.id(), "General", now));
      provisioners.forEach(provisioner -> provisioner.provision(workspace.id()));
      audit(
          workspace.id(),
          userId,
          "WORKSPACE_CREATED",
          workspace.id().toString(),
          Map.of("name", workspace.name()));
      return workspace;
    });
  }

  public Workspace update(
      UUID workspaceId, UUID userId, String name, String timezone, String currency) {
    requireAdmin(workspaceId, userId);
    return transactions.inTransaction(() -> {
      Workspace workspace = requireWorkspace(workspaceId);
      Workspace updated = workspace.update(name, timezone, currency);
      workspaceRepository.update(updated);
      audit(workspaceId, userId, "WORKSPACE_UPDATED", workspaceId.toString(), Map.of());
      return updated;
    });
  }

  public void delete(UUID workspaceId, UUID userId, String confirmName) {
    requireAdmin(workspaceId, userId);
    transactions.inTransaction(() -> {
      Workspace workspace = requireWorkspace(workspaceId);
      if (confirmName == null || !workspace.name().equals(confirmName.trim())) {
        throw ApplicationException.conflict(
            "CONFIRMATION_MISMATCH", "Workspace name confirmation does not match.");
      }
      workspaceRepository.deleteById(workspaceId);
      auditPort.record(
          new AuditEntry(
              workspaceId,
              userId,
              "WORKSPACE_DELETED",
              "workspace",
              workspaceId.toString(),
              Map.of("name", workspace.name())));
      return null;
    });
  }

  public List<WorkspaceMemberView> listMembers(UUID workspaceId, UUID userId) {
    requireMember(workspaceId, userId);
    return membershipRepository.listByWorkspace(workspaceId);
  }

  public WorkspaceMemberView upsertMember(
      UUID workspaceId, UUID actorUserId, String email, UserRole role) {
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      workspaceRepository
          .findByIdForUpdate(workspaceId)
          .orElseThrow(
              () -> ApplicationException.notFound("WORKSPACE_NOT_FOUND", "Workspace not found."));
      requireAdmin(workspaceId, actorUserId);
      UserAccount target =
          userRepository
              .findByEmail(UserAccount.normalizeEmail(email))
              .orElseThrow(() ->
                  ApplicationException.notFound(
                      "USER_NOT_FOUND", "No user with that email exists."));
      WorkspaceMember existing = membershipRepository.find(workspaceId, target.id()).orElse(null);
      if (existing != null
          && existing.isAdmin()
          && role != UserRole.ADMIN
          && membershipRepository.countByRole(workspaceId, UserRole.ADMIN) <= 1) {
        throw ApplicationException.conflict(
            "LAST_ADMIN_REQUIRED", "A workspace must keep at least one administrator.");
      }
      membershipRepository.upsert(
          new WorkspaceMember(workspaceId, target.id(), role, "ACTIVE", now));
      audit(
          workspaceId,
          actorUserId,
          "WORKSPACE_MEMBER_UPSERTED",
          target.id().toString(),
          Map.of("role", role.name()));
      return new WorkspaceMemberView(
          target.id(), target.email(), target.displayName(), role, "ACTIVE");
    });
  }

  public List<Project> listProjects(UUID workspaceId, UUID userId) {
    requireMember(workspaceId, userId);
    return projectRepository.listByWorkspace(workspaceId);
  }

  public Project createProject(UUID workspaceId, UUID userId, String name) {
    requireMember(workspaceId, userId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      String trimmed = name == null ? "" : name.trim();
      if (trimmed.isEmpty() || trimmed.length() > 160) {
        throw ApplicationException.validation(
            "INVALID_PROJECT_NAME", "Project name must be 1..160 characters.");
      }
      if (projectRepository.existsByWorkspaceAndName(workspaceId, trimmed)) {
        throw ApplicationException.conflict(
            "PROJECT_NAME_EXISTS", "A project with that name already exists in this workspace.");
      }
      Project project = new Project(idGenerator.nextId(), workspaceId, trimmed, now);
      projectRepository.insert(project);
      audit(
          workspaceId,
          userId,
          "PROJECT_CREATED",
          project.id().toString(),
          Map.of("name", project.name()));
      return project;
    });
  }

  public Project getProject(UUID projectId, UUID userId) {
    Project project =
        projectRepository
            .findById(projectId)
            .orElseThrow(
                () -> ApplicationException.notFound("PROJECT_NOT_FOUND", "Project not found."));
    requireMember(project.workspaceId(), userId);
    return project;
  }

  public Project renameProject(UUID projectId, UUID userId, String name) {
    Project project = getProject(projectId, userId);
    return transactions.inTransaction(() -> {
      Project renamed = project.rename(name);
      projectRepository.update(renamed);
      audit(project.workspaceId(), userId, "PROJECT_RENAMED", projectId.toString(), Map.of());
      return renamed;
    });
  }

  public void deleteProject(UUID projectId, UUID userId, String confirmName) {
    Project project = getProject(projectId, userId);
    requireAdmin(project.workspaceId(), userId);
    transactions.inTransaction(() -> {
      if (confirmName == null || !project.name().equals(confirmName.trim())) {
        throw ApplicationException.conflict(
            "CONFIRMATION_MISMATCH", "Project name confirmation does not match.");
      }
      projectRepository.deleteById(projectId);
      audit(project.workspaceId(), userId, "PROJECT_DELETED", projectId.toString(), Map.of());
      return null;
    });
  }

  // ---CONTINUE---

  private Workspace requireWorkspace(UUID workspaceId) {
    return workspaceRepository
        .findById(workspaceId)
        .orElseThrow(
            () -> ApplicationException.notFound("WORKSPACE_NOT_FOUND", "Workspace not found."));
  }

  private WorkspaceMember requireMember(UUID workspaceId, UUID userId) {
    requireWorkspace(workspaceId);
    return membershipRepository
        .find(workspaceId, userId)
        .filter(member -> "ACTIVE".equals(member.status()))
        .orElseThrow(() ->
            ApplicationException.forbidden(
                "WORKSPACE_ACCESS_DENIED", "You do not have access to this workspace."));
  }

  private void requireAdmin(UUID workspaceId, UUID userId) {
    WorkspaceMember member = requireMember(workspaceId, userId);
    if (!member.isAdmin()) {
      throw ApplicationException.forbidden(
          "ADMIN_ROLE_REQUIRED", "Workspace administrator role is required.");
    }
  }

  private void audit(
      UUID workspaceId, UUID actorId, String action, String entityId, Map<String, Object> detail) {
    auditPort.record(new AuditEntry(workspaceId, actorId, action, "workspace", entityId, detail));
  }
}
