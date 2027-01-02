package com.yippilo.studio.application.social;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.OAuthStateService.CreatedState;
import com.yippilo.studio.application.social.port.OAuthState;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.application.social.port.SocialOAuthProvider.OAuthAccountInfo;
import com.yippilo.studio.application.social.port.SocialOAuthProvider.OAuthProviderException;
import com.yippilo.studio.application.social.port.SocialOAuthProvider.OAuthTokenResponse;
import com.yippilo.studio.domain.social.AuthorizationStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Social account OAuth lifecycle (FR-SOC-001/004/007/010/011, T050/T051): authorization start with
 * state + PKCE, callback exchange with token encryption and eligibility resolution, token refresh
 * and expiry reconciliation, reconnect and disconnect with remote revocation. Tokens are never
 * returned by this service; callers only ever see account metadata.
 */
public final class SocialAccountService {

  /** OAuth start response returned to the SPA (no secrets). */
  public record OAuthStart(
      SocialPlatform platform,
      String authorizationUrl,
      Instant stateExpiresAt,
      List<String> scopes) {}

  /**
   * Per-platform OAuth readiness for the connect onboarding (no secrets): whether the platform's
   * developer app is configured, where those credentials come from, the exact redirect URI the
   * provider must have registered and which scopes are requested.
   */
  public record PlatformReadiness(
      SocialPlatform platform,
      String provider,
      boolean configured,
      String credentialSource,
      String redirectUri,
      String authorizationEndpoint,
      List<String> scopes) {}

  private final SocialAccountRepository accountRepository;
  private final OAuthStateService stateService;
  private final SocialTokenCipher tokenCipher;
  private final List<SocialOAuthProvider> oauthProviders;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final String oauthCallbackBaseUrl;

  public SocialAccountService(
      SocialAccountRepository accountRepository,
      OAuthStateService stateService,
      SocialTokenCipher tokenCipher,
      List<SocialOAuthProvider> oauthProviders,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock,
      String oauthCallbackBaseUrl) {
    this.accountRepository = accountRepository;
    this.stateService = stateService;
    this.tokenCipher = tokenCipher;
    this.oauthProviders = oauthProviders;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
    this.oauthCallbackBaseUrl = trimTrailingSlash(oauthCallbackBaseUrl);
  }

  public List<SocialAccount> list(UUID actorUserId, UUID userId) {
    SocialAccess.requireOwner(userId, actorUserId);
    reconcileExpiry(userId);
    return accountRepository.listByUser(userId).stream()
        .map(account -> {
          if (account.platform() == SocialPlatform.YOUTUBE
              && account.authorizationStatus() == AuthorizationStatus.EXPIRED
              && account.encryptedRefreshToken() != null) {
            try {
              return refreshToken(account);
            } catch (OAuthProviderException exception) {
              return accountRepository.findById(account.id()).orElse(account);
            }
          }
          return account;
        })
        .toList();
  }

  /**
   * OAuth readiness for every publish destination, so the connect onboarding can tell a connectable
   * platform from one whose developer app the operator has not configured yet (FR-SOC-001/004/007).
   * Server capability only: no user data and no secrets are returned.
   */
  public List<PlatformReadiness> platformReadiness() {
    return Arrays.stream(SocialPlatform.values())
        .map(platform ->
            oauthProviders.stream()
                .filter(provider -> provider.platforms().contains(platform))
                .findFirst()
                .map(provider ->
                    new PlatformReadiness(
                        platform,
                        provider.providerKey(),
                        provider.configured(platform),
                        provider.credentialSource(platform),
                        redirectUri(platform),
                        provider.authorizationEndpoint(platform),
                        provider.scopes(platform)))
                .orElseGet(() ->
                    new PlatformReadiness(
                        platform,
                        null,
                        false,
                        SocialOAuthAppService.SOURCE_NONE,
                        redirectUri(platform),
                        null,
                        List.of())))
        .toList();
  }

  /** Starts an OAuth redirect for a platform (state + PKCE); returns the authorization URL. */
  public OAuthStart startConnect(
      UUID actorUserId, UUID userId, SocialPlatform platform, String lookup) {
    SocialAccess.requireOwner(userId, actorUserId);
    SocialOAuthProvider provider = providerFor(platform);
    String redirectUri = redirectUri(platform);
    CreatedState created = stateService.create(actorUserId, platform, redirectUri);
    if (lookup != null && !lookup.isBlank()) {
      accountRepository.updateOAuthStateLookup(created.state(), lookup.trim());
    }
    String challenge = provider.supportsPkce(platform) ? created.codeChallenge() : null;
    String url;
    try {
      url = provider.authorizationUrl(platform, created.state(), challenge, redirectUri);
    } catch (OAuthProviderException exception) {
      // Missing or invalid OAuth app credentials are an operator configuration problem, not an
      // unexpected failure: surface the provider's actionable message as a 503 instead of a 500.
      throw ApplicationException.serviceUnavailable(
          exception.failureCode(), exception.getMessage());
    }
    return new OAuthStart(platform, url, created.expiresAt(), provider.scopes(platform));
  }

  /**
   * Completes the OAuth callback: consumes state, exchanges the code with the PKCE verifier,
   * resolves the account identity, encrypts tokens and upserts the account (metadata only).
   */
  public SocialAccount completeCallback(SocialPlatform platform, String code, String state) {
    OAuthState oauthState = stateService.consume(state, platform);
    SocialOAuthProvider provider = providerFor(platform);
    if (code == null || code.isBlank()) {
      throw ApplicationException.validation(
          "OAUTH_CODE_MISSING", "The provider did not return an authorization code.");
    }
    OAuthTokenResponse tokens;
    OAuthAccountInfo accountInfo;
    try {
      tokens =
          provider.exchangeCode(
              platform, code, oauthState.codeVerifier(), oauthState.redirectUri());
      accountInfo = provider.fetchAccount(platform, tokens.accessToken());
    } catch (OAuthProviderException exception) {
      throw ApplicationException.validation(
          exception.failureCode(), "OAuth exchange failed: " + exception.getMessage());
    }
    if (accountInfo == null || accountInfo.externalAccountId() == null) {
      throw ApplicationException.validation(
          "OAUTH_ACCOUNT_UNRESOLVED", "The provider did not return an account identity.");
    }
    Instant now = clock.instant();
    SocialAccount existing =
        accountRepository
            .findByExternal(oauthState.userId(), platform, accountInfo.externalAccountId())
            .orElse(null);
    UUID accountId = existing == null ? idGenerator.nextId() : existing.id();
    SocialTokenCipher.EncryptedSecret access =
        tokenCipher.encrypt(oauthState.userId(), accountId, tokens.accessToken());
    // Refresh tokens are persisted for YouTube (Google offline access) only: Google renews expired
    // access tokens with them, while Meta long-lived tokens are re-acquired by reconnecting.
    String retainedRefreshToken =
        keepsRefreshToken(platform)
                && (tokens.refreshToken() == null || tokens.refreshToken().isBlank())
                && existing != null
            ? decryptQuietly(existing, existing.encryptedRefreshToken(), existing.tokenKeyVersion())
            : tokens.refreshToken();
    SocialTokenCipher.EncryptedSecret refresh =
        !keepsRefreshToken(platform)
                || retainedRefreshToken == null
                || retainedRefreshToken.isBlank()
            ? null
            : tokenCipher.encrypt(oauthState.userId(), accountId, retainedRefreshToken);
    List<String> scopes =
        tokens.scopes() != null && !tokens.scopes().isEmpty()
            ? tokens.scopes()
            : accountInfo.scopes() != null && !accountInfo.scopes().isEmpty()
                ? accountInfo.scopes()
                : provider.scopes(platform);
    SocialAccount account;
    try {
      account =
          new SocialAccount(
              accountId,
              oauthState.userId(),
              null,
              platform,
              accountInfo.externalAccountId(),
              accountInfo.accountName(),
              accountInfo.accountType(),
              AuthorizationStatus.CONNECTED,
              scopes,
              access.ciphertext(),
              refresh == null ? null : refresh.ciphertext(),
              access.keyVersion(),
              tokens.expiresAt(),
              oauthState.userId(),
              null,
              existing == null ? now : existing.createdAt(),
              now);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_SOCIAL_ACCOUNT", exception.getMessage());
    }
    return transactions.inTransaction(() -> {
      SocialAccount stored = accountRepository.upsert(account);
      auditPort.record(
          new AuditEntry(
              oauthState.userId(),
              oauthState.userId(),
              existing == null ? "SOCIAL_ACCOUNT_CONNECTED" : "SOCIAL_ACCOUNT_RECONNECTED",
              "social_account",
              stored.id().toString(),
              Map.of(
                  "platform", platform.name(),
                  "externalAccountId", stored.externalAccountId(),
                  "accountType", stored.accountType())));
      return stored;
    });
  }

  /**
   * Reconnect an expired/invalidated account: refreshes the token from the stored refresh token.
   */
  public SocialAccount reconnect(UUID actorUserId, UUID userId, UUID accountId) {
    SocialAccess.requireOwner(userId, actorUserId);
    SocialAccount account = SocialAccess.requireAccount(accountRepository, userId, accountId);
    if (account.isConnected(clock.instant())) {
      return account;
    }
    try {
      return refreshToken(account);
    } catch (OAuthProviderException exception) {
      accountRepository.updateStatus(
          accountId,
          AuthorizationStatus.EXPIRED,
          "Reconnect required: " + exception.getMessage(),
          clock.instant());
      return accountRepository
          .findById(accountId)
          .orElseThrow(() ->
              ApplicationException.notFound(
                  "SOCIAL_ACCOUNT_NOT_FOUND", "Social account not found."));
    }
  }

  /** Disconnects an account, revokes remote tokens where possible and deletes stored tokens. */
  public void disconnect(UUID actorUserId, UUID userId, UUID accountId) {
    SocialAccess.requireOwner(userId, actorUserId);
    SocialAccount account = SocialAccess.requireAccount(accountRepository, userId, accountId);
    String token =
        decryptQuietly(account, account.encryptedAccessToken(), account.tokenKeyVersion());
    if (token != null) {
      try {
        providerFor(account.platform()).revoke(account.platform(), token);
      } catch (RuntimeException ignored) {
        // Remote revocation is best effort; the local tokens are deleted regardless.
      }
    }
    transactions.inTransaction(() -> {
      accountRepository.deleteById(accountId);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "SOCIAL_ACCOUNT_DISCONNECTED",
              "social_account",
              accountId.toString(),
              Map.of("platform", account.platform().name())));
    });
  }

  // ---- token refresh and expiry reconciliation ----

  private SocialOAuthProvider providerFor(SocialPlatform platform) {
    return oauthProviders.stream()
        .filter(provider -> provider.platforms().contains(platform))
        .findFirst()
        .orElseThrow(() ->
            ApplicationException.serviceUnavailable(
                "OAUTH_PROVIDER_NOT_CONFIGURED",
                "No OAuth provider is configured for " + platform.wire() + "."));
  }

  /**
   * Refresh tokens are stored for YouTube only (Google offline access); Meta reconnects instead.
   */
  static boolean keepsRefreshToken(SocialPlatform platform) {
    return platform == SocialPlatform.YOUTUBE;
  }

  private String redirectUri(SocialPlatform platform) {
    return oauthCallbackBaseUrl + "/api/v1/social/" + platform.wire() + "/callback";
  }

  private static String trimTrailingSlash(String value) {
    if (value == null) {
      return "";
    }
    String trimmed = value.trim();
    while (trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    return trimmed;
  }

  /** Refreshes the access token for an account using its stored refresh token (FR-SOC-010). */
  public SocialAccount refreshToken(SocialAccount account) {
    String refreshToken =
        decryptQuietly(account, account.encryptedRefreshToken(), account.tokenKeyVersion());
    if (refreshToken == null) {
      throw new OAuthProviderException(
          "REFRESH_TOKEN_MISSING",
          "No refresh token is stored for this account (refresh tokens are kept for YouTube only);"
              + " reconnect it to authorize again.");
    }
    OAuthTokenResponse tokens;
    try {
      tokens = providerFor(account.platform()).refresh(account.platform(), refreshToken);
    } catch (OAuthProviderException exception) {
      accountRepository.updateStatus(
          account.id(), AuthorizationStatus.EXPIRED, exception.getMessage(), clock.instant());
      throw exception;
    }
    Instant now = clock.instant();
    SocialTokenCipher.EncryptedSecret access =
        tokenCipher.encrypt(account.tokenScopeId(), account.id(), tokens.accessToken());
    SocialTokenCipher.EncryptedSecret refresh =
        tokenCipher.encrypt(
            account.tokenScopeId(),
            account.id(),
            tokens.refreshToken() == null || tokens.refreshToken().isBlank()
                ? refreshToken
                : tokens.refreshToken());
    List<String> scopes =
        tokens.scopes() != null && !tokens.scopes().isEmpty() ? tokens.scopes() : account.scopes();
    SocialAccount updated;
    try {
      updated =
          new SocialAccount(
              account.id(),
              account.userId(),
              account.aadScopeId(),
              account.platform(),
              account.externalAccountId(),
              account.accountName(),
              account.accountType(),
              AuthorizationStatus.CONNECTED,
              scopes,
              access.ciphertext(),
              refresh.ciphertext(),
              access.keyVersion(),
              tokens.expiresAt(),
              account.connectedBy(),
              null,
              account.createdAt(),
              now);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_SOCIAL_ACCOUNT", exception.getMessage());
    }
    return accountRepository.upsert(updated);
  }

  /**
   * Marks CONNECTED accounts whose token expiry has passed as EXPIRED so publishing pauses with a
   * reconnect requirement (FR-SOC-010, T051).
   */
  public int reconcileExpiry(UUID userId) {
    return accountRepository.markExpired(clock.instant());
  }

  /** Ensures an account is usable for publishing, refreshing its token when possible. */
  public SocialAccount ensureUsable(SocialAccount account) {
    Instant now = clock.instant();
    if (account.isConnected(now)) {
      return account;
    }
    if (account.authorizationStatus() == AuthorizationStatus.CONNECTED
        || account.authorizationStatus() == AuthorizationStatus.EXPIRED
        || account.authorizationStatus() == AuthorizationStatus.PENDING
        || account.authorizationStatus() == AuthorizationStatus.REVOKED) {
      if (account.encryptedRefreshToken() != null) {
        try {
          return refreshToken(account);
        } catch (OAuthProviderException ignored) {
          // fall through to explicit connection-required error
        }
      }
    }
    throw ApplicationException.conflict(
        "SOCIAL_ACCOUNT_NOT_CONNECTED",
        "The "
            + account.platform().wire()
            + " account is not connected or its authorization expired; reconnect it first.");
  }

  /** Decrypts the access token for an adapter call (never exposed to API clients). */
  public String accessToken(SocialAccount account) {
    String token =
        decryptQuietly(account, account.encryptedAccessToken(), account.tokenKeyVersion());
    if (token == null) {
      throw ApplicationException.conflict(
          "SOCIAL_ACCOUNT_NOT_CONNECTED", "The social account has no stored access token.");
    }
    return token;
  }

  /** Decrypts the refresh token for an adapter call (may be null). */
  public String refreshTokenValue(SocialAccount account) {
    return decryptQuietly(account, account.encryptedRefreshToken(), account.tokenKeyVersion());
  }

  /** Marks an account EXPIRED after a provider reported an authentication failure. */
  public void markAuthFailure(SocialAccount account, String detail) {
    accountRepository.updateStatus(
        account.id(),
        AuthorizationStatus.EXPIRED,
        detail == null ? "Provider rejected the token" : detail,
        clock.instant());
  }

  private String decryptQuietly(SocialAccount account, byte[] ciphertext, String keyVersion) {
    if (ciphertext == null) {
      return null;
    }
    try {
      return tokenCipher.decrypt(account.tokenScopeId(), account.id(), ciphertext, keyVersion);
    } catch (RuntimeException exception) {
      return null;
    }
  }
}
