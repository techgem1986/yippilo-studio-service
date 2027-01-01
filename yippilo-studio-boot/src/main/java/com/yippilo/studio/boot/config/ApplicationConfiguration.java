package com.yippilo.studio.boot.config;

import com.yippilo.studio.application.identity.AccountDeletionService;
import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.identity.IdentityBootstrapService;
import com.yippilo.studio.application.identity.IdentityPolicy;
import com.yippilo.studio.application.identity.IdentityService;
import com.yippilo.studio.application.identity.port.AccountDeletionPort;
import com.yippilo.studio.application.identity.port.AuthSessionRevoker;
import com.yippilo.studio.application.identity.port.EmailTokenRepository;
import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.MailPort;
import com.yippilo.studio.application.shared.port.PasswordHasher;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import java.time.Clock;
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
      PasswordHasher passwordHasher,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new IdentityBootstrapService(
        userRepository, passwordHasher, auditPort, transactions, idGenerator, clock);
  }

  /** Platform administrator gate used by the global provider hub and admin settings (persona 2). */
  @Bean
  public AdminGuard adminGuard(UserRepository userRepository) {
    return new AdminGuard(userRepository);
  }

  @Bean
  @Order(1)
  public ApplicationRunner localBootstrapRunner(
      IdentityBootstrapService bootstrapService, IdentityProperties properties,
      @org.springframework.beans.factory.annotation.Value("${firebase.enabled:false}") boolean firebaseEnabled) {
    return args -> {
      IdentityProperties.Bootstrap bootstrap = properties.getBootstrap();
      if (!bootstrap.isEnabled() || firebaseEnabled) {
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
                  bootstrap.getAdminDisplayName()));
      log.info(
          created
              ? "Local administrator bootstrapped from configuration"
              : "Local bootstrap skipped: users already exist");
    };
  }

  @Bean
  public AccountDeletionService accountDeletionService(
      UserRepository userRepository,
      PasswordHasher passwordHasher,
      AuthSessionRevoker sessionRevoker,
      AccountDeletionPort deletionPort,
      ObjectStoragePort objectStoragePort,
      AuditPort auditPort,
      TransactionRunner transactions) {
    return new AccountDeletionService(
        userRepository,
        passwordHasher,
        sessionRevoker,
        deletionPort,
        objectStoragePort,
        auditPort,
        transactions);
  }
}
