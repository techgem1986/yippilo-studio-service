package com.yippilo.studio.application.identity.port;

import com.yippilo.studio.domain.identity.UserAccount;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository {

  Optional<UserAccount> findById(UUID id);

  /** Case-insensitive lookup by email. */
  Optional<UserAccount> findByEmail(String email);

  void insert(UserAccount user);

  void update(UserAccount user);

  boolean existsByEmail(String email);

  long count();
}
