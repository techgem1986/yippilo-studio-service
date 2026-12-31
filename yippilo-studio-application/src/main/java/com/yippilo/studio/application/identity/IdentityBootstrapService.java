package com.yippilo.studio.application.identity;

import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.PasswordHasher;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserRole;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;

/**
 * Local administrator bootstrap (FR-AUTH-003). Creates the first platform administrator account
 * when no user exists yet; creator accounts own their data directly, so no workspace, membership or
 * project rows are provisioned.
 */
public final class IdentityBootstrapService {

  public record BootstrapCommand(
      String adminEmail, String adminPassword, String adminDisplayName) {}

  private final UserRepository userRepository;
  private final PasswordHasher passwordHasher;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public IdentityBootstrapService(
      UserRepository userRepository,
      PasswordHasher passwordHasher,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.userRepository = userRepository;
    this.passwordHasher = passwordHasher;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  /**
   * Creates the local administrator when no users exist yet. Returns false when the installation is
   * already bootstrapped.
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
      auditPort.record(
          new AuditEntry(
              admin.id(),
              admin.id(),
              "BOOTSTRAP_ADMIN_CREATED",
              "user",
              admin.id().toString(),
              Map.of("adminEmail", admin.email())));
      return true;
    });
  }
}
