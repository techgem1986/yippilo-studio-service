package com.yippilo.studio.domain.social;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A connected social account (SRS §6.2 social_accounts, FR-SOC-001/004/007/010/011). Tokens are
 * stored encrypted by the persistence layer; this record only carries metadata and the encrypted
 * token bytes — the application layer owns encryption via the shared {@code SecretCipher}.
 */
public record SocialAccount(
    UUID id,
    UUID userId,
    UUID aadScopeId,
    SocialPlatform platform,
    String externalAccountId,
    String accountName,
    String accountType,
    AuthorizationStatus authorizationStatus,
    List<String> scopes,
    byte[] encryptedAccessToken,
    byte[] encryptedRefreshToken,
    String tokenKeyVersion,
    Instant tokenExpiresAt,
    UUID connectedBy,
    String lastError,
    Instant createdAt,
    Instant updatedAt) {

  public SocialAccount {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(platform, "platform");
    externalAccountId = requireText(externalAccountId, "externalAccountId", 160);
    accountName = requireText(accountName, "accountName", 200);
    accountType = accountType == null || accountType.isBlank() ? "CHANNEL" : accountType.trim();
    Objects.requireNonNull(authorizationStatus, "authorizationStatus");
    scopes = scopes == null ? List.of() : List.copyOf(scopes);
    encryptedAccessToken = encryptedAccessToken == null ? null : encryptedAccessToken.clone();
    encryptedRefreshToken = encryptedRefreshToken == null ? null : encryptedRefreshToken.clone();
    tokenKeyVersion = tokenKeyVersion == null ? "" : tokenKeyVersion.trim();
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  /**
   * Scope the token ciphertext is bound to: the legacy workspace id for rows migrated from the
   * workspace model, otherwise the owning account.
   */
  public UUID tokenScopeId() {
    return aadScopeId == null ? userId : aadScopeId;
  }

  public boolean isConnected(Instant now) {
    return authorizationStatus == AuthorizationStatus.CONNECTED
        && (tokenExpiresAt == null || tokenExpiresAt.isAfter(now));
  }

  public SocialAccount withStatus(AuthorizationStatus status, String error, Instant now) {
    return new SocialAccount(
        id,
        userId,
        aadScopeId,
        platform,
        externalAccountId,
        accountName,
        accountType,
        status,
        scopes,
        encryptedAccessToken,
        encryptedRefreshToken,
        tokenKeyVersion,
        tokenExpiresAt,
        connectedBy,
        error,
        createdAt,
        now);
  }

  private static String requireText(String value, String field, int max) {
    String trimmed = value == null ? "" : value.trim();
    if (trimmed.isEmpty() || trimmed.length() > max) {
      throw new IllegalArgumentException(field + " must be 1.." + max + " characters");
    }
    return trimmed;
  }
}
