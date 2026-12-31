package com.yippilo.studio.application.identity;

import com.yippilo.studio.application.identity.port.AccountDeletionPort;
import com.yippilo.studio.application.identity.port.AuthSessionRevoker;
import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.PasswordHasher;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserRole;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Permanent account deletion (persona 1 Settings → Delete account). Re-validates the password,
 * refuses to delete the last platform administrator, removes stored objects first, then deletes the
 * account (owned rows cascade) and revokes every session.
 */
public final class AccountDeletionService {

  private final UserRepository userRepository;
  private final PasswordHasher passwordHasher;
  private final AuthSessionRevoker sessionRevoker;
  private final AccountDeletionPort deletionPort;
  private final ObjectStoragePort objectStoragePort;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;

  public AccountDeletionService(
      UserRepository userRepository,
      PasswordHasher passwordHasher,
      AuthSessionRevoker sessionRevoker,
      AccountDeletionPort deletionPort,
      ObjectStoragePort objectStoragePort,
      AuditPort auditPort,
      TransactionRunner transactions) {
    this.userRepository = userRepository;
    this.passwordHasher = passwordHasher;
    this.sessionRevoker = sessionRevoker;
    this.deletionPort = deletionPort;
    this.objectStoragePort = objectStoragePort;
    this.auditPort = auditPort;
    this.transactions = transactions;
  }

  public void deleteAccount(UUID actorUserId, String password, String confirmation) {
    if (actorUserId == null) {
      throw ApplicationException.unauthorized("UNAUTHENTICATED", "Sign in to delete your account.");
    }
    UserAccount account =
        userRepository
            .findById(actorUserId)
            .orElseThrow(() -> ApplicationException.notFound("USER_NOT_FOUND", "User not found."));
    if (confirmation == null || !"DELETE".equalsIgnoreCase(confirmation.trim())) {
      throw ApplicationException.validation(
          "CONFIRMATION_REQUIRED", "Type DELETE to confirm account deletion.");
    }
    if (password == null || password.isBlank()) {
      throw ApplicationException.validation("PASSWORD_REQUIRED", "Enter your password to delete.");
    }
    if (!passwordHasher.matches(password, account.passwordHash())) {
      throw ApplicationException.forbidden("INVALID_PASSWORD", "The password does not match.");
    }
    if (account.role() == UserRole.ADMIN && deletionPort.countAdmins() <= 1) {
      throw ApplicationException.conflict(
          "LAST_ADMIN", "The last administrator account cannot be deleted.");
    }
    deleteStoredObjects(actorUserId);
    transactions.inTransaction(() -> {
      auditPort.record(
          new AuditEntry(
              actorUserId,
              actorUserId,
              "ACCOUNT_DELETED",
              "user",
              actorUserId.toString(),
              Map.of("email", account.email())));
      deletionPort.deleteUserRow(actorUserId);
      return null;
    });
    sessionRevoker.revokeAllForUser(actorUserId);
  }

  private void deleteStoredObjects(UUID userId) {
    List<String> keys = deletionPort.listObjectKeys(userId);
    for (String key : keys) {
      try {
        objectStoragePort.delete(key);
      } catch (RuntimeException exception) {
        // Best effort: the database rows are removed regardless; orphaned objects are inert.
      }
    }
    try {
      objectStoragePort.deletePrefix("users/" + userId + "/");
    } catch (RuntimeException exception) {
      // Same as above: deletion of the account must not be blocked by storage cleanup.
    }
  }
}
