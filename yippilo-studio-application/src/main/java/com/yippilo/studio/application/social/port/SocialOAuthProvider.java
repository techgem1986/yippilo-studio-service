package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Instant;
import java.util.List;

/**
 * OAuth 2.0 provider port for social platforms (FR-SOC-001/004/007, T050). One implementation per
 * OAuth vendor (Google for YouTube, Meta for Facebook Pages and Instagram). Redirects always carry
 * a one-time state and a PKCE {@code S256} challenge.
 */
public interface SocialOAuthProvider {

  /** The vendor/provider key this implementation handles (for example "google" or "meta"). */
  String providerKey();

  /** Platforms this provider authorizes. */
  List<SocialPlatform> platforms();

  /** Scopes requested for the platform (read + publish as configured by the operator). */
  List<String> scopes(SocialPlatform platform);

  boolean supportsPkce(SocialPlatform platform);

  /**
   * True when the operator has configured usable developer-app credentials for the platform, so a
   * connection can be started. Drives the onboarding readiness view (no secrets are exposed).
   */
  default boolean configured(SocialPlatform platform) {
    return true;
  }

  /**
   * Where the effective app credentials come from: {@code ENVIRONMENT} (deployment variables),
   * {@code APP_SETTINGS} (stored in-app by an administrator) or {@code NONE}.
   */
  default String credentialSource(SocialPlatform platform) {
    return configured(platform) ? "ENVIRONMENT" : "NONE";
  }

  /**
   * Authorization endpoint base URL the provider will redirect to (for example {@code
   * https://accounts.google.com}). Exposed by the readiness endpoint so the UI can flag a
   * deployment pointed at a local OAuth stub instead of the real provider.
   */
  default String authorizationEndpoint(SocialPlatform platform) {
    return null;
  }

  /** Builds the authorization URL with state + code_challenge. */
  String authorizationUrl(
      SocialPlatform platform, String state, String codeChallenge, String redirectUri);

  /** Exchanges the authorization code for tokens. */
  OAuthTokenResponse exchangeCode(
      SocialPlatform platform, String code, String codeVerifier, String redirectUri);

  /** Refreshes an access token using the refresh token. */
  OAuthTokenResponse refresh(SocialPlatform platform, String refreshToken);

  /** Resolves the account identity + type/eligibility after authorization. */
  OAuthAccountInfo fetchAccount(SocialPlatform platform, String accessToken);

  /** Revokes the token at the provider on disconnect (best effort). */
  void revoke(SocialPlatform platform, String token);

  /** Token response; {@code expiresAt} is null when the provider does not report expiry. */
  record OAuthTokenResponse(
      String accessToken,
      String refreshToken,
      Instant expiresAt,
      List<String> scopes,
      String tokenType) {}

  /** Account identity, display name, type and granted scopes from the provider. */
  record OAuthAccountInfo(
      String externalAccountId,
      String accountName,
      String accountType,
      List<String> scopes,
      String detail) {}

  /** Raised when the provider rejects a token/refresh or OAuth exchange. */
  class OAuthProviderException extends RuntimeException {
    private final String failureCode;

    public OAuthProviderException(String failureCode, String message) {
      super(message);
      this.failureCode = failureCode;
    }

    public String failureCode() {
      return failureCode;
    }
  }
}
