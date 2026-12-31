package com.yippilo.studio.application.identity.port;

import java.util.List;
import java.util.UUID;

/**
 * Data-removal boundary for permanent account deletion. Implementations collect the account's
 * stored object keys before the user row is deleted (the database cascades every owned row).
 */
public interface AccountDeletionPort {

  /** Object-storage keys owned by the account (media asset versions and video render outputs). */
  List<String> listObjectKeys(UUID userId);

  /** Deletes the user row; owned rows cascade. Returns the number of deleted user rows (0 or 1). */
  int deleteUserRow(UUID userId);

  /** Number of platform administrator accounts (the last one may not delete itself). */
  long countAdmins();
}
