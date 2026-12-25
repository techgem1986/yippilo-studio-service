package com.yippilo.studio.application.identity.port;

import com.yippilo.studio.domain.identity.EmailToken;
import com.yippilo.studio.domain.identity.EmailTokenPurpose;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface EmailTokenRepository {

  void insert(EmailToken token);

  Optional<EmailToken> findByHash(String tokenHash);

  void markConsumed(UUID tokenId, Instant consumedAt);

  /** Removes previously issued, still-usable tokens of the same purpose for a user. */
  void deleteUsableFor(UUID userId, EmailTokenPurpose purpose);
}
