package com.yippilo.studio.application.social;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SecretCipherUnavailableException;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.OAuthAppCredentials;
import com.yippilo.studio.application.social.port.SocialOAuthApp;
import com.yippilo.studio.application.social.port.SocialOAuthAppRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Platform-level OAuth developer app credentials (FR-SOC-001/004/007). In a multi-tenant deployment
 * one Google/Meta app serves every user: an administrator stores it in-app, encrypted at rest, so
 * end users only ever click "Connect". Secrets are never returned — callers see a masked view.
 */
public final class SocialOAuthAppService {

  /** Providers an app can be configured for (Google covers YouTube, Meta covers FB + Instagram). */
  public static final List<String> PROVIDERS = List.of("google", "meta");

  public static final String SOURCE_APP_SETTINGS = "APP_SETTINGS";
  public static final String SOURCE_NONE = "NONE";

  /** Masked view of a provider app: never includes the client secret. */
  public record OAuthAppView(
      String provider,
      String clientId,
      boolean secretConfigured,
      String source,
      Instant updatedAt) {}

  private final SocialOAuthAppRepository repository;
  private final SecretCipher secretCipher;
  private final AdminGuard adminGuard;
  private final TransactionRunner transactions;
  private final AuditPort auditPort;
  private final Clock clock;

  public SocialOAuthAppService(
      SocialOAuthAppRepository repository,
      SecretCipher secretCipher,
      AdminGuard adminGuard,
      TransactionRunner transactions,
      AuditPort auditPort,
      Clock clock) {
    this.repository = repository;
    this.secretCipher = secretCipher;
    this.adminGuard = adminGuard;
    this.transactions = transactions;
    this.auditPort = auditPort;
    this.clock = clock;
  }

  /** Lists the masked app configuration per provider (user administrators only). */
  public List<OAuthAppView> list(UUID actorUserId, UUID userId) {
    adminGuard.requireAdmin(actorUserId);
    return PROVIDERS.stream().map(this::view).toList();
  }

  /** Stores (or replaces) the app credentials; a blank secret preserves an existing one. */
  public OAuthAppView save(
      UUID actorUserId, UUID userId, String provider, String clientId, String clientSecret) {
    adminGuard.requireAdmin(actorUserId);
    String normalized = normalizeProvider(provider);
    String id = clientId == null ? "" : clientId.trim();
    String secret = clientSecret == null ? "" : clientSecret.trim();
    if (id.isEmpty() || id.length() > 255) {
      throw ApplicationException.validation(
          "INVALID_OAUTH_APP", "clientId is required and must be at most 255 characters.");
    }
    Instant now = clock.instant();
    SocialOAuthApp stored =
        transactions.inTransaction(() -> {
          SocialOAuthApp existing =
              secret.isEmpty() ? repository.findByProvider(normalized).orElse(null) : null;
          if (secret.isEmpty() && existing == null) {
            throw ApplicationException.validation(
                "INVALID_OAUTH_APP",
                "clientSecret is required when configuring an app for the first time.");
          }
          SecretCipher.EncryptedSecret encrypted =
              secret.isEmpty()
                  ? new SecretCipher.EncryptedSecret(
                      existing.encryptedClientSecret(), existing.secretKeyVersion())
                  : encrypt(normalized, secret);
          SocialOAuthApp saved =
              repository.upsert(
                  new SocialOAuthApp(
                      normalized,
                      id,
                      encrypted.ciphertext(),
                      encrypted.keyVersion(),
                      actorUserId,
                      now));
          auditPort.record(
              new AuditEntry(
                  userId,
                  actorUserId,
                  "SOCIAL_OAUTH_APP_CONFIGURED",
                  "social_oauth_app",
                  normalized,
                  Map.of("provider", normalized, "clientId", id)));
          return saved;
        });
    return viewOf(stored);
  }

  /** Removes the stored app credentials for a provider. */
  public List<OAuthAppView> clear(UUID actorUserId, UUID userId, String provider) {
    adminGuard.requireAdmin(actorUserId);
    String normalized = normalizeProvider(provider);
    transactions.inTransaction(() -> {
      repository.deleteByProvider(normalized);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "SOCIAL_OAUTH_APP_REMOVED",
              "social_oauth_app",
              normalized,
              Map.of("provider", normalized)));
      return null;
    });
    return list(actorUserId, userId);
  }

  /** Effective credentials used to build authorization URLs and exchange codes. */
  public Optional<OAuthAppCredentials> effectiveCredentials(String provider) {
    String normalized = normalizeProviderOrNull(provider);
    if (normalized == null) {
      return Optional.empty();
    }
    return repository
        .findByProvider(normalized)
        .map(this::decryptQuietly)
        .filter(OAuthAppCredentials::complete);
  }

  /** Where the effective credentials come from: APP_SETTINGS or NONE. */
  public String credentialSource(String provider) {
    String normalized = normalizeProviderOrNull(provider);
    if (normalized == null) {
      return SOURCE_NONE;
    }
    boolean stored =
        repository
            .findByProvider(normalized)
            .map(this::decryptQuietly)
            .filter(OAuthAppCredentials::complete)
            .isPresent();
    return stored ? SOURCE_APP_SETTINGS : SOURCE_NONE;
  }

  private OAuthAppView view(String provider) {
    Optional<SocialOAuthApp> stored = repository.findByProvider(provider);
    return stored
        .map(this::viewOf)
        .orElseGet(() -> new OAuthAppView(provider, null, false, SOURCE_NONE, null));
  }

  private OAuthAppView viewOf(SocialOAuthApp app) {
    return new OAuthAppView(
        app.provider(), app.clientId(), true, SOURCE_APP_SETTINGS, app.updatedAt());
  }

  private SecretCipher.EncryptedSecret encrypt(String provider, String secret) {
    try {
      return secretCipher.encrypt(secret, aad(provider));
    } catch (SecretCipherUnavailableException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new ApplicationException(
          "OAUTH_APP_ENCRYPTION_FAILED",
          ErrorCategory.INTERNAL,
          "The OAuth app secret could not be encrypted with the configured key material.",
          exception);
    }
  }

  private OAuthAppCredentials decryptQuietly(SocialOAuthApp app) {
    try {
      return new OAuthAppCredentials(
          app.clientId(),
          secretCipher.decrypt(
              app.encryptedClientSecret(), app.secretKeyVersion(), aad(app.provider())));
    } catch (RuntimeException exception) {
      return new OAuthAppCredentials(app.clientId(), null);
    }
  }

  private static String aad(String provider) {
    return "social-oauth-app:" + provider;
  }

  private static String normalizeProvider(String provider) {
    String normalized = normalizeProviderOrNull(provider);
    if (normalized == null) {
      throw ApplicationException.validation(
          "INVALID_OAUTH_PROVIDER", "provider must be google or meta.");
    }
    return normalized;
  }

  private static String normalizeProviderOrNull(String provider) {
    if (provider == null || provider.isBlank()) {
      return null;
    }
    String normalized = provider.trim().toLowerCase(Locale.ROOT);
    return PROVIDERS.contains(normalized) ? normalized : null;
  }
}
