package com.yippilo.studio.boot.config;

import com.yippilo.studio.application.identity.IdentityBootstrapService;
import com.yippilo.studio.application.identity.IdentityPolicy;
import com.yippilo.studio.application.identity.IdentityService;
import com.yippilo.studio.application.identity.port.AuthSessionRevoker;
import com.yippilo.studio.application.identity.port.EmailTokenRepository;
import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.MailPort;
import com.yippilo.studio.application.shared.port.PasswordHasher;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.application.workspace.port.MembershipRepository;
import com.yippilo.studio.application.workspace.port.ProjectRepository;
import com.yippilo.studio.application.workspace.port.WorkspaceProvisioner;
import com.yippilo.studio.application.workspace.port.WorkspaceRepository;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/** Wires framework-free application services to adapter ports and infrastructure beans. */
@Configuration
public class ApplicationConfiguration {

  private static final Logger log = LoggerFactory.getLogger(ApplicationConfiguration.class);

  @Bean
  public IdentityPolicy identityPolicy(IdentityProperties properties) {
    return new IdentityPolicy(
        properties.isAllowRegistration(),
        properties.getMaxFailedLogins(),
        properties.getLockDuration(),
        properties.getVerificationTokenTtl(),
        properties.getPasswordResetTokenTtl());
  }

  @Bean
  public IdentityService identityService(
      UserRepository userRepository,
      EmailTokenRepository emailTokenRepository,
      PasswordHasher passwordHasher,
      MailPort mailPort,
      AuditPort auditPort,
      AuthSessionRevoker sessionRevoker,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock,
      IdentityPolicy identityPolicy) {
    return new IdentityService(
        userRepository,
        emailTokenRepository,
        passwordHasher,
        mailPort,
        auditPort,
        sessionRevoker,
        transactions,
        idGenerator,
        clock,
        identityPolicy);
  }

  @Bean
  public IdentityBootstrapService identityBootstrapService(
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
    return new IdentityBootstrapService(
        userRepository,
        workspaceRepository,
        membershipRepository,
        projectRepository,
        provisioners,
        passwordHasher,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  @Bean
  public WorkspaceService workspaceService(
      WorkspaceRepository workspaceRepository,
      MembershipRepository membershipRepository,
      ProjectRepository projectRepository,
      UserRepository userRepository,
      List<WorkspaceProvisioner> provisioners,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new WorkspaceService(
        workspaceRepository,
        membershipRepository,
        projectRepository,
        userRepository,
        provisioners,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  @Bean
  @Order(1)
  public ApplicationRunner localBootstrapRunner(
      IdentityBootstrapService bootstrapService, IdentityProperties properties) {
    return args -> {
      IdentityProperties.Bootstrap bootstrap = properties.getBootstrap();
      if (!bootstrap.isEnabled()) {
        return;
      }
      if (bootstrap.getAdminPassword() == null || bootstrap.getAdminPassword().isBlank()) {
        log.warn(
            "Local administrator bootstrap skipped: YIPPILO_BOOTSTRAP_ADMIN_PASSWORD is not set");
        return;
      }
      boolean created =
          bootstrapService.bootstrapIfNeeded(
              new IdentityBootstrapService.BootstrapCommand(
                  bootstrap.getAdminEmail(),
                  bootstrap.getAdminPassword(),
                  bootstrap.getAdminDisplayName(),
                  bootstrap.getWorkspaceName(),
                  bootstrap.getTimezone(),
                  bootstrap.getCurrency()));
      log.info(
          created
              ? "Local administrator and workspace bootstrapped from configuration"
              : "Local bootstrap skipped: users already exist");
    };
  }
}
