package com.yippilo.studio.application.identity.port;

import com.yippilo.studio.domain.identity.UserAccount;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository {

  Optional<UserAccount> findById(UUID id);

  /** Locks the user until the current transaction completes. */
  Optional<UserAccount> findByIdForUpdate(UUID id);

  /** Case-insensitive lookup by email. */
  Optional<UserAccount> findByEmail(String email);

  Optional<UserAccount> findByEmailForUpdate(String email);

  Optional<UserAccount> findByFirebaseUid(String uid);

  boolean hasFirebaseIdentity(UUID userId);

  void insertFirebaseIdentity(UUID userId, String uid);

  void insert(UserAccount user);

  void update(UserAccount user);

  boolean existsByEmail(String email);

  long count();

  /** Serializes initial administrator creation across application processes. */
  void lockBootstrap();
}
