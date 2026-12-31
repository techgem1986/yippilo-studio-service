package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.social.AuthorizationStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for connected social accounts and OAuth state (FR-SOC-001..011). */
public interface SocialAccountRepository {

  /** Inserts or updates by (user, platform, externalAccountId). */
  SocialAccount upsert(SocialAccount account);

  Optional<SocialAccount> findById(UUID id);

  Optional<SocialAccount> findByIdForUpdate(UUID id);

  Optional<SocialAccount> findByExternal(
      UUID userId, SocialPlatform platform, String externalAccountId);

  List<SocialAccount> listByUser(UUID userId);

  boolean deleteById(UUID id);

  /** Accounts whose token ciphertext is still bound to a legacy AAD scope (V020 migration). */
  List<SocialAccount> listWithLegacyScope();

  /** Rewrites token ciphertext to the account scope and clears aad_scope_id. */
  boolean migrateTokenScope(
      UUID id,
      byte[] encryptedAccessToken,
      byte[] encryptedRefreshToken,
      String keyVersion,
      Instant now);

  /** Marks expired CONNECTED accounts as EXPIRED (token_expires_at in the past). */
  int markExpired(Instant now);

  /** Updates only the status/last error columns. */
  boolean updateStatus(UUID id, AuthorizationStatus status, String error, Instant now);

  void insertOAuthState(OAuthState state);

  /** Records an optional account lookup hint with the state (never a secret). */
  boolean updateOAuthStateLookup(String state, String lookup);

  Optional<OAuthState> consumeOAuthState(String state);

  int deleteExpiredOAuthStates(Instant now);
}
