package com.yippilo.studio.application.social.port;

import java.time.Instant;
import java.util.UUID;

/**
 * A platform-level OAuth developer app (one per provider, shared by every workspace). The client
 * secret is stored encrypted with {@code SecretCipher}; only the ciphertext is persisted.
 */
public record SocialOAuthApp(
    String provider,
    String clientId,
    byte[] encryptedClientSecret,
    String secretKeyVersion,
    UUID updatedBy,
    Instant updatedAt) {}
