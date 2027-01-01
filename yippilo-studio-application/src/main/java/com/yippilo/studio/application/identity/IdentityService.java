package com.yippilo.studio.application.identity;

import com.yippilo.studio.application.identity.port.AuthSessionRevoker;
import com.yippilo.studio.application.identity.port.EmailTokenRepository;
import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.SecretTokens;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.MailMessage;
import com.yippilo.studio.application.shared.port.MailPort;
import com.yippilo.studio.application.shared.port.PasswordHasher;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.identity.EmailToken;
import com.yippilo.studio.domain.identity.EmailTokenPurpose;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Authentication, controlled registration, profile and email-token flows (FR-AUTH-001/002/004). */
public final class IdentityService {

  private static final int MIN_PASSWORD_LENGTH = 10;

  private record AuthenticationResult(UserAccount user, ApplicationException error) {}

  private final UserRepository userRepository;
  private final EmailTokenRepository tokenRepository;
  private final PasswordHasher passwordHasher;
  private final MailPort mailPort;
  private final AuditPort auditPort;
  private final AuthSessionRevoker sessionRevoker;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final IdentityPolicy policy;

  public IdentityService(
      UserRepository userRepository,
      EmailTokenRepository tokenRepository,
      PasswordHasher passwordHasher,
      MailPort mailPort,
      AuditPort auditPort,
      AuthSessionRevoker sessionRevoker,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock,
      IdentityPolicy policy) {
    this.userRepository = userRepository;
    this.tokenRepository = tokenRepository;
    this.passwordHasher = passwordHasher;
    this.mailPort = mailPort;
    this.auditPort = auditPort;
    this.sessionRevoker = sessionRevoker;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
    this.policy = policy;
  }

  public UserAccount authenticate(String email, String rawPassword) {
    Instant now = clock.instant();
    String normalized = UserAccount.normalizeEmail(email);
    AuthenticationResult result =
        transactions.inTransaction(() -> authenticateLocked(normalized, rawPassword, now));
    if (result.error() != null) {
      throw result.error();
    }
    return result.user();
  }

  private AuthenticationResult authenticateLocked(
      String normalized, String rawPassword, Instant now) {
    UserAccount user = userRepository.findByEmailForUpdate(normalized).orElse(null);
    if (user == null) {
      audit(null, null, "LOGIN_FAILED", "user", null, Map.of("reason", "unknown_account"));
      return new AuthenticationResult(
          null,
          ApplicationException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password."));
    }
    if (!user.isActive()) {
      audit(
          null,
          user.id(),
          "LOGIN_FAILED",
          "user",
          user.id().toString(),
          Map.of("reason", "disabled"));
      return new AuthenticationResult(
          null, ApplicationException.forbidden("ACCOUNT_DISABLED", "This account is disabled."));
    }
    if (user.isLocked(now)) {
      audit(
          null,
          user.id(),
          "LOGIN_FAILED",
          "user",
          user.id().toString(),
          Map.of("reason", "locked"));
      return new AuthenticationResult(
          null,
          ApplicationException.rateLimited(
              "ACCOUNT_LOCKED", "Too many failed sign-in attempts. Try again later."));
    }
    if (!passwordHasher.matches(rawPassword, user.passwordHash())) {
      userRepository.update(
          user.registerFailedLogin(now, policy.maxFailedLogins(), policy.lockDuration()));
      audit(
          null,
          user.id(),
          "LOGIN_FAILED",
          "user",
          user.id().toString(),
          Map.of("reason", "bad_password"));
      return new AuthenticationResult(
          null,
          ApplicationException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password."));
    }
    UserAccount updated = user.registerSuccessfulLogin(now);
    userRepository.update(updated);
    audit(null, updated.id(), "LOGIN_SUCCEEDED", "user", updated.id().toString(), Map.of());
    return new AuthenticationResult(updated, null);
  }

  public UserAccount profile(UUID userId) {
    return userRepository
        .findById(userId)
        .orElseThrow(() -> ApplicationException.notFound("USER_NOT_FOUND", "User not found."));
  }

  public boolean hasFirebaseIdentity(UUID userId) {
    return userRepository.hasFirebaseIdentity(userId);
  }

  public UserAccount updateProfile(
      UUID userId, String displayName, String email, Map<String, Object> preferences) {
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      UserAccount user = lockedProfile(userId);
      String newEmail = email == null ? user.email() : UserAccount.normalizeEmail(email);
      if (!newEmail.equals(user.email()) && userRepository.hasFirebaseIdentity(userId)) {
        throw ApplicationException.validation(
            "FIREBASE_EMAIL_MANAGED", "Firebase accounts cannot change their email here.");
      }
      if (!newEmail.equals(user.email()) && userRepository.existsByEmail(newEmail)) {
        throw ApplicationException.conflict(
            "EMAIL_ALREADY_EXISTS", "That email address is already registered.");
      }
      UserAccount updated =
          user.withProfile(displayName == null ? user.displayName() : displayName, newEmail, now);
      if (preferences != null) {
        updated = updated.withPreferences(preferences, now);
      }
      userRepository.update(updated);
      audit(null, userId, "PROFILE_UPDATED", "user", userId.toString(), Map.of());
      return updated;
    });
  }

  public UserAccount register(String email, String rawPassword, String displayName) {
    if (!policy.allowRegistration()) {
      throw ApplicationException.forbidden(
          "REGISTRATION_DISABLED",
          "Self-registration is disabled. Ask a user administrator for an invitation.");
    }
    validatePassword(rawPassword);
    Instant now = clock.instant();
    String normalized = UserAccount.normalizeEmail(email);
    if (userRepository.existsByEmail(normalized)) {
      throw ApplicationException.conflict(
          "EMAIL_ALREADY_EXISTS", "That email address is already registered.");
    }
    return transactions.inTransaction(() -> {
      UserAccount user =
          UserAccount.create(
              idGenerator.nextId(),
              normalized,
              passwordHasher.hash(rawPassword),
              displayName,
              UserRole.MEMBER,
              false,
              now);
      userRepository.insert(user);
      issueToken(user, EmailTokenPurpose.VERIFY_EMAIL, policy.verificationTokenTtl(), now);
      audit(null, user.id(), "USER_REGISTERED", "user", user.id().toString(), Map.of());
      return user;
    });
  }

  public void verifyEmail(String rawToken) {
    Instant now = clock.instant();
    transactions.inTransaction(() -> {
      EmailToken token = requireUsableToken(rawToken, EmailTokenPurpose.VERIFY_EMAIL, now);
      UserAccount user = lockedProfile(token.userId());
      userRepository.update(user.verified(now));
      audit(null, user.id(), "EMAIL_VERIFIED", "user", user.id().toString(), Map.of());
      return null;
    });
  }

  /** Resolve Firebase accounts by immutable UID, never by an untrusted email match. */
  public UserAccount findOrCreateFromFirebase(String uid, String email, String displayName) {
    Instant now = clock.instant();
    String normalized = UserAccount.normalizeEmail(email);
    return transactions.inTransaction(() -> {
      // Serialize provisioning, including competing sign-ins for the same email.
      userRepository.lockBootstrap();
      UserAccount existing = userRepository.findByFirebaseUid(uid).orElse(null);
      if (existing != null) {
        if (!existing.isActive()) {
          throw ApplicationException.forbidden("ACCOUNT_DISABLED", "This account is disabled.");
        }
        UserAccount updated = existing.registerSuccessfulLogin(now);
        userRepository.update(updated);
        audit(null, updated.id(), "LOGIN_SUCCEEDED", "user", updated.id().toString(), Map.of());
        return updated;
      }
      if (userRepository.existsByEmail(normalized)) {
        throw ApplicationException.conflict(
            "EMAIL_ALREADY_EXISTS", "This email belongs to an existing account.");
      }
      UserAccount user =
          UserAccount.create(
              idGenerator.nextId(),
              normalized,
              "[firebase]",
              displayName == null || displayName.isBlank() ? normalized : displayName,
              UserRole.MEMBER,
              true,
              now);
      userRepository.insert(user);
      userRepository.insertFirebaseIdentity(user.id(), uid);
      audit(
          null,
          user.id(),
          "USER_REGISTERED_VIA_FIREBASE",
          "user",
          user.id().toString(),
          Map.of());
      return user;
    });
  }

  /** Silent for unknown accounts to avoid account enumeration. */
  public void requestPasswordReset(String email) {
    Instant now = clock.instant();
    userRepository
        .findByEmail(UserAccount.normalizeEmail(email))
        .filter(UserAccount::isActive)
        .ifPresent(user ->
            transactions.inTransaction(() -> {
              issueToken(
                  user, EmailTokenPurpose.PASSWORD_RESET, policy.passwordResetTokenTtl(), now);
              audit(
                  null,
                  user.id(),
                  "PASSWORD_RESET_REQUESTED",
                  "user",
                  user.id().toString(),
                  Map.of());
              return null;
            }));
  }

  public void confirmPasswordReset(String rawToken, String newPassword) {
    validatePassword(newPassword);
    Instant now = clock.instant();
    transactions.inTransaction(() -> {
      EmailToken token = requireUsableToken(rawToken, EmailTokenPurpose.PASSWORD_RESET, now);
      UserAccount user = lockedProfile(token.userId());
      userRepository.update(user.withPasswordHash(passwordHasher.hash(newPassword), now));
      audit(null, user.id(), "PASSWORD_RESET_COMPLETED", "user", user.id().toString(), Map.of());
      sessionRevoker.revokeAllForUser(user.id());
      return null;
    });
  }

  private EmailToken requireUsableToken(String rawToken, EmailTokenPurpose purpose, Instant now) {
    if (rawToken == null || rawToken.isBlank()) {
      throw ApplicationException.validation(
          "INVALID_TOKEN", "This token is invalid or has expired.");
    }
    return tokenRepository
        .consume(SecretTokens.sha256Hex(rawToken.trim()), purpose, now)
        .orElseThrow(() ->
            ApplicationException.validation(
                "INVALID_TOKEN", "This token is invalid or has expired."));
  }

  private UserAccount lockedProfile(UUID userId) {
    return userRepository
        .findByIdForUpdate(userId)
        .orElseThrow(() -> ApplicationException.notFound("USER_NOT_FOUND", "User not found."));
  }

  private void issueToken(UserAccount user, EmailTokenPurpose purpose, Duration ttl, Instant now) {
    tokenRepository.deleteUsableFor(user.id(), purpose);
    String rawToken = SecretTokens.generate();
    EmailToken token =
        new EmailToken(
            idGenerator.nextId(),
            user.id(),
            purpose,
            SecretTokens.sha256Hex(rawToken),
            now.plus(ttl),
            null,
            now);
    tokenRepository.insert(token);
    String subject =
        purpose == EmailTokenPurpose.VERIFY_EMAIL
            ? "Verify your Yippilo Studio email"
            : "Reset your Yippilo Studio password";
    String label =
        purpose == EmailTokenPurpose.VERIFY_EMAIL
            ? "Verification token: "
            : "Password reset token: ";
    mailPort.send(
        new MailMessage(
            user.email(),
            subject,
            label + rawToken + "\nThis token expires in " + ttl.toMinutes() + " minutes."));
  }

  private static void validatePassword(String rawPassword) {
    if (rawPassword == null || rawPassword.length() < MIN_PASSWORD_LENGTH) {
      throw ApplicationException.validation(
          "WEAK_PASSWORD", "Password must be at least " + MIN_PASSWORD_LENGTH + " characters.");
    }
  }

  // ---CONTINUE---

  private void audit(
      UUID userId,
      UUID actorId,
      String action,
      String entityType,
      String entityId,
      Map<String, Object> detail) {
    auditPort.record(new AuditEntry(userId, actorId, action, entityType, entityId, detail));
  }
}
