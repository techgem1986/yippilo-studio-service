package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Instant;
import java.util.UUID;

/**
 * Short-lived OAuth state record (CSRF protection + PKCE verifier). Stored server-side keyed by the
 * opaque {@code state}; single-use: consuming marks it consumed atomically.
 */
public record OAuthState(
    String state,
    UUID workspaceId,
    UUID userId,
    SocialPlatform platform,
    String codeVerifier,
    String redirectUri,
    String accountLookup,
    Instant expiresAt,
    Instant consumedAt,
    Instant createdAt) {}
