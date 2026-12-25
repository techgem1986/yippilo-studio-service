package com.yippilo.studio.application.identity.port;

import com.yippilo.studio.domain.identity.EmailToken;
import com.yippilo.studio.domain.identity.EmailTokenPurpose;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface EmailTokenRepository {

  void insert(EmailToken token);

  /** Atomically consumes an unexpired token and returns it exactly once. */
  Optional<EmailToken> consume(String tokenHash, EmailTokenPurpose purpose, Instant consumedAt);

  /** Removes previously issued, still-usable tokens of the same purpose for a user. */
  void deleteUsableFor(UUID userId, EmailTokenPurpose purpose);
}
