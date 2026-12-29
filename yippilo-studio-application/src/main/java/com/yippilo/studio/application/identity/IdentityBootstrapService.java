package com.yippilo.studio.application.identity;

import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.PasswordHasher;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.port.MembershipRepository;
import com.yippilo.studio.application.workspace.port.ProjectRepository;
import com.yippilo.studio.application.workspace.port.WorkspaceProvisioner;
import com.yippilo.studio.application.workspace.port.WorkspaceRepository;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.workspace.Project;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceMember;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Local single-user bootstrap (FR-AUTH-003): creates the first admin, workspace and project. */
public final class IdentityBootstrapService {

  public record BootstrapCommand(
      String adminEmail,
      String adminPassword,
      String adminDisplayName,
      String workspaceName,
      String timezone,
      String currency) {}

  private final UserRepository userRepository;
  private final WorkspaceRepository workspaceRepository;
  private final MembershipRepository membershipRepository;
  private final ProjectRepository projectRepository;
  private final List<WorkspaceProvisioner> provisioners;
  private final PasswordHasher passwordHasher;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public IdentityBootstrapService(
      UserRepository userRepository,
      WorkspaceRepository workspaceRepository,
      MembershipRepository membershipRepository,
      ProjectRepository projectRepository,
      List<WorkspaceProvisioner> provisioners,
      PasswordHasher passwordHasher,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.userRepository = userRepository;
    this.workspaceRepository = workspaceRepository;
    this.membershipRepository = membershipRepository;
    this.projectRepository = projectRepository;
    this.provisioners = List.copyOf(provisioners);
    this.passwordHasher = passwordHasher;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  /**
   * Creates the local administrator, workspace, admin membership and default project when no users
   * exist yet. Returns false when the installation is already bootstrapped.
   */
  public boolean bootstrapIfNeeded(BootstrapCommand command) {
    if (command.adminEmail() == null
        || command.adminEmail().isBlank()
        || command.adminPassword() == null
        || command.adminPassword().isBlank()) {
      throw new IllegalArgumentException(
          "Bootstrap requires an administrator email and password from configuration");
    }
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      userRepository.lockBootstrap();
      if (userRepository.count() > 0) {
        return false;
      }
      UserAccount admin =
          UserAccount.create(
              idGenerator.nextId(),
              command.adminEmail(),
              passwordHasher.hash(command.adminPassword()),
              command.adminDisplayName() == null || command.adminDisplayName().isBlank()
                  ? "Local Administrator"
                  : command.adminDisplayName(),
              UserRole.ADMIN,
              true,
              now);
      userRepository.insert(admin);

      Workspace workspace =
          new Workspace(
              idGenerator.nextId(),
              command.workspaceName() == null || command.workspaceName().isBlank()
                  ? "Local Workspace"
                  : command.workspaceName(),
              WorkspaceType.LOCAL,
              admin.id(),
              command.timezone() == null || command.timezone().isBlank()
                  ? "UTC"
                  : command.timezone(),
              command.currency() == null || command.currency().isBlank()
                  ? "USD"
                  : command.currency(),
              now);
      workspaceRepository.insert(workspace);
      membershipRepository.upsert(
          new WorkspaceMember(workspace.id(), admin.id(), UserRole.ADMIN, "ACTIVE", now));
      projectRepository.insert(new Project(idGenerator.nextId(), workspace.id(), "Core", now));
      provisioners.forEach(provisioner -> provisioner.provision(workspace.id()));
      auditPort.record(
          new AuditEntry(
              workspace.id(),
              admin.id(),
              "BOOTSTRAP_ADMIN_CREATED",
              "workspace",
              workspace.id().toString(),
              Map.of("adminEmail", admin.email())));
      return true;
    });
  }
}
