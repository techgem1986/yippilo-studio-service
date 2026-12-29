package com.yippilo.studio.application.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.OAuthAppCredentials;
import com.yippilo.studio.application.social.port.SocialOAuthApp;
import com.yippilo.studio.application.social.port.SocialOAuthAppRepository;
import com.yippilo.studio.application.social.port.SocialOAuthCredentialSource;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceType;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * FR-SOC-001/004/007: one platform-owned Google/Meta app serves every tenant. An ADMIN stores it
 * in-app (encrypted at rest, secret never returned); deployment environment configuration wins when
 * present so a hosted deployment can lock the platform app.
 */
class SocialOAuthAppServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private static final UUID WORKSPACE = new UUID(0, 1);
  private static final UUID ADMIN = new UUID(0, 2);

  private final Map<String, SocialOAuthApp> rows = new HashMap<>();
  private SocialOAuthAppRepository repository;
  private SocialOAuthCredentialSource environment;
  private WorkspaceService workspaceService;
  private SocialOAuthAppService service;

  /** Minimal reversible stand-in for the AES-GCM cipher; the AAD prefix stays bound. */
  private static final class FakeCipher implements SecretCipher {
    @Override
    public String activeKeyVersion() {
      return "k1";
    }

    @Override
    public EncryptedSecret encrypt(String plaintext, String associatedData) {
      String bound = associatedData + "|" + plaintext;
      return new EncryptedSecret(
          java.util.Base64.getEncoder().encode(bound.getBytes(StandardCharsets.UTF_8)), "k1");
    }

    @Override
    public String decrypt(byte[] ciphertext, String keyVersion, String associatedData) {
      String value =
          new String(java.util.Base64.getDecoder().decode(ciphertext), StandardCharsets.UTF_8);
      String prefix = associatedData + "|";
      if (!value.startsWith(prefix)) {
        throw new IllegalArgumentException("AAD mismatch");
      }
      return value.substring(prefix.length());
    }
  }

  private static TransactionRunner directTransactions() {
    return new TransactionRunner() {
      @Override
      public <T> T inTransaction(Supplier<T> work) {
        return work.get();
      }
    };
  }

  private SocialOAuthAppService serviceWith(SocialOAuthCredentialSource credentialSource) {
    return new SocialOAuthAppService(
        repository,
        credentialSource,
        new FakeCipher(),
        workspaceService,
        directTransactions(),
        mock(AuditPort.class),
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @BeforeEach
  void setUp() {
    rows.clear();
    repository = mock(SocialOAuthAppRepository.class);
    when(repository.findByProvider(any()))
        .thenAnswer(invocation -> Optional.ofNullable(rows.get(invocation.getArgument(0))));
    when(repository.upsert(any()))
        .thenAnswer(invocation -> {
          SocialOAuthApp app = invocation.getArgument(0);
          rows.put(app.provider(), app);
          return app;
        });
    environment = provider -> Optional.empty();

    org.mockito.Mockito.doAnswer(
            invocation -> {
              rows.remove(invocation.getArgument(0));
              return null;
            })
        .when(repository)
        .deleteByProvider(any());

    workspaceService = mock(WorkspaceService.class);
    when(workspaceService.get(any(), any()))
        .thenAnswer(invocation ->
            new WorkspaceView(
                new Workspace(
                    WORKSPACE, "Tenant workspace", WorkspaceType.LOCAL, ADMIN, "UTC", "USD", NOW),
                UserRole.ADMIN));
    service = serviceWith(environment);
  }

  @Test
  void adminStoresThePlatformAppAndEveryTenantCanResolveIt() {
    assertThat(service.effectiveCredentials("google")).isEmpty();
    assertThat(service.credentialSource("google")).isEqualTo(SocialOAuthAppService.SOURCE_NONE);

    SocialOAuthAppService.OAuthAppView saved =
        service.save(ADMIN, WORKSPACE, "google", "  client-1 ", "secret-1");

    assertThat(saved.provider()).isEqualTo("google");
    assertThat(saved.clientId()).isEqualTo("client-1");
    assertThat(saved.secretConfigured()).isTrue();
    assertThat(saved.source()).isEqualTo(SocialOAuthAppService.SOURCE_APP_SETTINGS);
    assertThat(saved.updatedAt()).isEqualTo(NOW);
    // The secret is stored encrypted, never in clear text.
    assertThat(new String(rows.get("google").encryptedClientSecret(), StandardCharsets.UTF_8))
        .doesNotContain("secret-1");
    // Effective credentials are resolved per call, for any workspace, and normalized.
    assertThat(service.effectiveCredentials("GOOGLE"))
        .contains(new OAuthAppCredentials("client-1", "secret-1"));
    assertThat(service.credentialSource("google"))
        .isEqualTo(SocialOAuthAppService.SOURCE_APP_SETTINGS);
    assertThat(service.list(ADMIN, WORKSPACE))
        .extracting(SocialOAuthAppService.OAuthAppView::provider)
        .containsExactly("google", "meta");
  }

  @Test
  void environmentCredentialsWinSoAHostedDeploymentCanLockTheApp() {
    SocialOAuthAppService locked =
        serviceWith(provider -> Optional.of(new OAuthAppCredentials("env-client", "env-secret")));

    assertThat(locked.effectiveCredentials("google"))
        .contains(new OAuthAppCredentials("env-client", "env-secret"));
    assertThat(locked.credentialSource("google"))
        .isEqualTo(SocialOAuthAppService.SOURCE_ENVIRONMENT);

    assertThatThrownBy(() -> locked.save(ADMIN, WORKSPACE, "google", "client-1", "secret-1"))
        .isInstanceOf(ApplicationException.class)
        .extracting(error -> ((ApplicationException) error).code())
        .isEqualTo("OAUTH_APP_LOCKED_BY_ENVIRONMENT");
    verify(repository, never()).upsert(any());
  }

  @Test
  void clearRemovesTheStoredAppAndValidationRejectsBadInput() {
    service.save(ADMIN, WORKSPACE, "meta", "client-2", "secret-2");

    List<SocialOAuthAppService.OAuthAppView> remaining = service.clear(ADMIN, WORKSPACE, "meta");
    SocialOAuthAppService.OAuthAppView meta =
        remaining.stream().filter(view -> view.provider().equals("meta")).findFirst().orElseThrow();
    assertThat(meta.source()).isEqualTo(SocialOAuthAppService.SOURCE_NONE);
    assertThat(meta.clientId()).isNull();
    assertThat(service.effectiveCredentials("meta")).isEmpty();

    assertThatThrownBy(() -> service.save(ADMIN, WORKSPACE, "tiktok", "c", "s"))
        .isInstanceOf(ApplicationException.class)
        .extracting(error -> ((ApplicationException) error).code())
        .isEqualTo("INVALID_OAUTH_PROVIDER");
    assertThatThrownBy(() -> service.save(ADMIN, WORKSPACE, "google", " ", "secret-1"))
        .isInstanceOf(ApplicationException.class)
        .extracting(error -> ((ApplicationException) error).code())
        .isEqualTo("INVALID_OAUTH_APP");
    assertThatThrownBy(() -> service.save(ADMIN, WORKSPACE, "google", "client-1", " "))
        .isInstanceOf(ApplicationException.class)
        .extracting(error -> ((ApplicationException) error).code())
        .isEqualTo("INVALID_OAUTH_APP");
  }
}
