package com.yippilo.studio.application.social;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.social.port.OAuthState;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * OAuth state + PKCE helper (T050, FR-SOC-001/004/007): creates a random, single-use state with a
 * PKCE code verifier (S256 challenge), validates and consumes the state on callback, and rejects
 * expired/reused states (CSRF + replay protection).
 */
public final class OAuthStateService {

  /** OAuth state TTL; the user must finish consent within this window. */
  public static final Duration STATE_TTL = Duration.ofMinutes(10);

  private final SocialAccountRepository accountRepository;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();

  public OAuthStateService(
      SocialAccountRepository accountRepository, IdGenerator idGenerator, Clock clock) {
    this.accountRepository = accountRepository;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  /** Created state + PKCE challenge for an authorization redirect. */
  public record CreatedState(
      String state, String codeVerifier, String codeChallenge, Instant expiresAt) {}

  public CreatedState create(
      UUID workspaceId, UUID userId, SocialPlatform platform, String redirectUri) {
    byte[] stateBytes = new byte[32];
    random.nextBytes(stateBytes);
    byte[] verifierBytes = new byte[64];
    random.nextBytes(verifierBytes);
    String state = base64Url(stateBytes);
    String verifier = base64Url(verifierBytes);
    Instant now = clock.instant();
    Instant expiresAt = now.plus(STATE_TTL);
    accountRepository.insertOAuthState(
        new OAuthState(
            state,
            workspaceId,
            userId,
            platform,
            verifier,
            redirectUri,
            null,
            expiresAt,
            null,
            now));
    return new CreatedState(state, verifier, codeChallenge(verifier), expiresAt);
  }

  /**
   * Validates and consumes the state for the callback. Returns the stored state or throws {@code
   * OAUTH_STATE_INVALID} for unknown/expired/reused states and {@code OAUTH_PLATFORM_MISMATCH} when
   * the state belongs to a different platform.
   */
  public OAuthState consume(String state, SocialPlatform platform) {
    if (state == null || state.isBlank()) {
      throw ApplicationException.validation("OAUTH_STATE_INVALID", "OAuth state is required.");
    }
    Optional<OAuthState> stored = accountRepository.consumeOAuthState(state.trim());
    OAuthState oauthState =
        stored.orElseThrow(() ->
            ApplicationException.validation(
                "OAUTH_STATE_INVALID",
                "The OAuth state is unknown, expired or already used. Start the connection again."));
    if (oauthState.platform() != platform) {
      throw ApplicationException.validation(
          "OAUTH_PLATFORM_MISMATCH", "The OAuth state does not belong to this platform.");
    }
    if (oauthState.expiresAt().isBefore(clock.instant())) {
      throw ApplicationException.validation(
          "OAUTH_STATE_EXPIRED", "The OAuth state expired. Start the connection again.");
    }
    return oauthState;
  }

  public int purgeExpired() {
    return accountRepository.deleteExpiredOAuthStates(clock.instant().minus(Duration.ofHours(1)));
  }

  /** PKCE S256 code challenge for a verifier. */
  public static String codeChallenge(String verifier) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return base64Url(digest.digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }

  private static String base64Url(byte[] bytes) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
}
