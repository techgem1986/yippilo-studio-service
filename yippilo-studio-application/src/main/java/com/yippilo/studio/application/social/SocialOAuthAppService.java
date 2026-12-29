package com.yippilo.studio.application.social;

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
import com.yippilo.studio.application.social.port.SocialOAuthCredentialSource;
import com.yippilo.studio.application.workspace.WorkspaceService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Platform-level OAuth developer app credentials (FR-SOC-001/004/007). In a multi-tenant deployment
 * one Google/Meta app serves every workspace: the operator configures it once (environment
 * variables) or a workspace administrator stores it in-app, encrypted at rest, so end users only
 * ever click "Connect". Secrets are never returned — callers see a masked view.
 */
public final class SocialOAuthAppService {

  /** Providers an app can be configured for (Google covers YouTube, Meta covers FB + Instagram). */
  public static final List<String> PROVIDERS = List.of("google", "meta");

  public static final String SOURCE_ENVIRONMENT = "ENVIRONMENT";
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
  private final SocialOAuthCredentialSource environment;
  private final SecretCipher secretCipher;
  private final WorkspaceService workspaceService;
  private final TransactionRunner transactions;
  private final AuditPort auditPort;
  private final Clock clock;

  public SocialOAuthAppService(
      SocialOAuthAppRepository repository,
      SocialOAuthCredentialSource environment,
      SecretCipher secretCipher,
      WorkspaceService workspaceService,
      TransactionRunner transactions,
      AuditPort auditPort,
      Clock clock) {
    this.repository = repository;
    this.environment = environment;
    this.secretCipher = secretCipher;
    this.workspaceService = workspaceService;
    this.transactions = transactions;
    this.auditPort = auditPort;
    this.clock = clock;
  }

  /** Lists the masked app configuration per provider (workspace administrators only). */
  public List<OAuthAppView> list(UUID actorUserId, UUID workspaceId) {
    SocialAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    return PROVIDERS.stream().map(this::view).toList();
  }

  /** Stores (or replaces) the app credentials for a provider; requires a workspace ADMIN. */
  public OAuthAppView save(
      UUID actorUserId, UUID workspaceId, String provider, String clientId, String clientSecret) {
    SocialAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    String normalized = normalizeProvider(provider);
    if (environment.resolve(normalized).isPresent()) {
      throw ApplicationException.conflict(
          "OAUTH_APP_LOCKED_BY_ENVIRONMENT",
          "This deployment configures the "
              + normalized
              + " OAuth app through environment variables; in-app app settings are disabled.");
    }
    String id = clientId == null ? "" : clientId.trim();
    String secret = clientSecret == null ? "" : clientSecret.trim();
    if (id.isEmpty() || id.length() > 255) {
      throw ApplicationException.validation(
          "INVALID_OAUTH_APP", "clientId is required and must be at most 255 characters.");
    }
    if (secret.isEmpty()) {
      throw ApplicationException.validation(
          "INVALID_OAUTH_APP", "clientSecret is required to store the " + normalized + " app.");
    }
    SecretCipher.EncryptedSecret encrypted = encrypt(normalized, secret);
    Instant now = clock.instant();
    SocialOAuthApp stored =
        transactions.inTransaction(() -> {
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
                  workspaceId,
                  actorUserId,
                  "SOCIAL_OAUTH_APP_CONFIGURED",
                  "social_oauth_app",
                  normalized,
                  Map.of("provider", normalized, "clientId", id)));
          return saved;
        });
    return viewOf(stored);
  }

  /** Removes the stored app credentials for a provider (falls back to the environment, if any). */
  public List<OAuthAppView> clear(UUID actorUserId, UUID workspaceId, String provider) {
    SocialAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    String normalized = normalizeProvider(provider);
    transactions.inTransaction(() -> {
      repository.deleteByProvider(normalized);
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "SOCIAL_OAUTH_APP_REMOVED",
              "social_oauth_app",
              normalized,
              Map.of("provider", normalized)));
      return null;
    });
    return list(actorUserId, workspaceId);
  }

  /**
   * Effective credentials used to build authorization URLs and exchange codes: environment first,
   * then the stored app settings. Never logged or returned to clients.
   */
  public Optional<OAuthAppCredentials> effectiveCredentials(String provider) {
    String normalized = normalizeProviderOrNull(provider);
    if (normalized == null) {
      return Optional.empty();
    }
    Optional<OAuthAppCredentials> fromEnvironment =
        environment.resolve(normalized).filter(OAuthAppCredentials::complete);
    if (fromEnvironment.isPresent()) {
      return fromEnvironment;
    }
    return repository
        .findByProvider(normalized)
        .map(this::decryptQuietly)
        .filter(OAuthAppCredentials::complete);
  }

  /** Where the effective credentials come from: ENVIRONMENT, APP_SETTINGS or NONE. */
  public String credentialSource(String provider) {
    String normalized = normalizeProviderOrNull(provider);
    if (normalized == null) {
      return SOURCE_NONE;
    }
    if (environment.resolve(normalized).filter(OAuthAppCredentials::complete).isPresent()) {
      return SOURCE_ENVIRONMENT;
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
    Optional<OAuthAppCredentials> fromEnvironment =
        environment.resolve(provider).filter(OAuthAppCredentials::complete);
    Optional<SocialOAuthApp> stored = repository.findByProvider(provider);
    if (fromEnvironment.isPresent()) {
      return new OAuthAppView(
          provider,
          fromEnvironment.get().clientId(),
          true,
          SOURCE_ENVIRONMENT,
          stored.map(SocialOAuthApp::updatedAt).orElse(null));
    }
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
