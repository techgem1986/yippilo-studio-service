package com.yippilo.studio.application.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.application.social.port.SocialOAuthProvider.OAuthProviderException;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * FR-SOC-001/004/007: starting a connection must surface an unconfigured provider as an actionable
 * 503 ({@code OAUTH_PROVIDER_NOT_CONFIGURED}) instead of an unexpected 500.
 */
class SocialAccountServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-26T10:00:00Z");
  private static final UUID USER = new UUID(0, 1);

  private SocialAccountRepository repository;
  private SocialOAuthProvider provider;
  private SocialAccountService service;
  private SocialTokenCipher cipher;

  @BeforeEach
  void setUp() {
    repository = mock(SocialAccountRepository.class);
    provider = mock(SocialOAuthProvider.class);
    cipher = mock(SocialTokenCipher.class);
    when(provider.platforms()).thenReturn(List.of(SocialPlatform.YOUTUBE));
    when(provider.supportsPkce(any())).thenReturn(true);
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    service =
        new SocialAccountService(
            repository,
            new OAuthStateService(repository, mock(IdGenerator.class), clock),
            cipher,
            List.of(provider),
            mock(AuditPort.class),
            mock(TransactionRunner.class),
            mock(IdGenerator.class),
            clock,
            "http://localhost:8080");
  }

  @Test
  void refreshesExpiredYoutubeAccessTokenEvenBeforeStatusReconciliation() {
    UUID id = UUID.randomUUID();
    var account =
        new com.yippilo.studio.domain.social.SocialAccount(
            id,
            USER,
            null,
            SocialPlatform.YOUTUBE,
            "channel",
            "Channel",
            "CHANNEL",
            com.yippilo.studio.domain.social.AuthorizationStatus.CONNECTED,
            List.of(),
            new byte[] {1},
            new byte[] {2},
            "k1",
            NOW.minusSeconds(1),
            USER,
            null,
            NOW,
            NOW);
    when(cipher.decrypt(USER, id, account.encryptedRefreshToken(), "k1")).thenReturn("refresh");
    when(provider.refresh(SocialPlatform.YOUTUBE, "refresh"))
        .thenReturn(
            new SocialOAuthProvider.OAuthTokenResponse(
                "access", null, NOW.plusSeconds(3600), List.of(), "Bearer"));
    when(cipher.encrypt(USER, id, "access"))
        .thenReturn(new SocialTokenCipher.EncryptedSecret(new byte[] {3}, "k2"));
    when(cipher.encrypt(USER, id, "refresh"))
        .thenReturn(new SocialTokenCipher.EncryptedSecret(new byte[] {4}, "k2"));
    when(repository.upsert(any())).thenAnswer(invocation -> invocation.getArgument(0));

    var refreshed = service.ensureUsable(account);
    assertThat(refreshed.isConnected(NOW)).isTrue();
    assertThat(refreshed.encryptedRefreshToken()).containsExactly(4);
    assertThat(refreshed.tokenKeyVersion()).isEqualTo("k2");

    when(repository.listByUser(USER))
        .thenReturn(
            List.of(
                account.withStatus(
                    com.yippilo.studio.domain.social.AuthorizationStatus.EXPIRED, null, NOW)));
    assertThat(service.list(USER, USER))
        .singleElement()
        .satisfies(result -> assertThat(result.isConnected(NOW)).isTrue());
  }

  @Test
  void startConnectSurfacesUnconfiguredProviderAsServiceUnavailable() {
    when(provider.authorizationUrl(any(), anyString(), anyString(), anyString()))
        .thenThrow(
            new OAuthProviderException(
                "OAUTH_PROVIDER_NOT_CONFIGURED",
                "Google OAuth is not configured. Configure it under Admin Settings, Social OAuth Apps."));

    assertThatThrownBy(() -> service.startConnect(USER, USER, SocialPlatform.YOUTUBE, null))
        .isInstanceOf(ApplicationException.class)
        .satisfies(thrown -> {
          ApplicationException exception = (ApplicationException) thrown;
          assertThat(exception.code()).isEqualTo("OAUTH_PROVIDER_NOT_CONFIGURED");
          assertThat(exception.category()).isEqualTo(ErrorCategory.SERVICE_UNAVAILABLE);
          assertThat(exception.getMessage()).contains("Admin Settings, Social OAuth Apps");
        });
  }

  @Test
  void startConnectReturnsAuthorizationUrlWithStateAndCallbackRedirectUri() {
    when(provider.authorizationUrl(any(), anyString(), anyString(), anyString()))
        .thenReturn("https://accounts.google.com/o/oauth2/v2/auth?state=state-1");
    when(provider.scopes(any()))
        .thenReturn(List.of("https://www.googleapis.com/auth/youtube.upload"));

    SocialAccountService.OAuthStart start =
        service.startConnect(USER, USER, SocialPlatform.YOUTUBE, "My channel");

    assertThat(start.platform()).isEqualTo(SocialPlatform.YOUTUBE);
    assertThat(start.authorizationUrl()).contains("state=state-1");
    assertThat(start.stateExpiresAt()).isEqualTo(NOW.plus(OAuthStateService.STATE_TTL));
  }

  @Test
  void platformReadinessReportsConfiguredAndUnconfiguredDestinations() {
    when(provider.providerKey()).thenReturn("google");
    when(provider.configured(SocialPlatform.YOUTUBE)).thenReturn(true);
    when(provider.credentialSource(SocialPlatform.YOUTUBE)).thenReturn("APP_SETTINGS");
    when(provider.scopes(SocialPlatform.YOUTUBE)).thenReturn(List.of("scope-a"));

    List<SocialAccountService.PlatformReadiness> readiness = service.platformReadiness();

    assertThat(readiness)
        .extracting(SocialAccountService.PlatformReadiness::platform)
        .containsExactly(SocialPlatform.YOUTUBE, SocialPlatform.FACEBOOK, SocialPlatform.INSTAGRAM);
    assertThat(readiness.get(0))
        .isEqualTo(
            new SocialAccountService.PlatformReadiness(
                SocialPlatform.YOUTUBE,
                "google",
                true,
                "APP_SETTINGS",
                "http://localhost:8080/api/v1/social/youtube/callback",
                null,
                List.of("scope-a")));
    // No Meta provider is registered in this fixture, so Meta destinations are not connectable.
    assertThat(readiness.get(1).configured()).isFalse();
    assertThat(readiness.get(1).provider()).isNull();
    assertThat(readiness.get(1).credentialSource()).isEqualTo("NONE");
    assertThat(readiness.get(2).configured()).isFalse();
  }

  @Test
  void platformReadinessReportsNotConfiguredWhenCredentialsAreMissing() {
    when(provider.providerKey()).thenReturn("google");
    when(provider.configured(SocialPlatform.YOUTUBE)).thenReturn(false);
    when(provider.credentialSource(SocialPlatform.YOUTUBE)).thenReturn("NONE");

    SocialAccountService.PlatformReadiness youtube = service.platformReadiness().get(0);

    assertThat(youtube.provider()).isEqualTo("google");
    assertThat(youtube.configured()).isFalse();
    assertThat(youtube.credentialSource()).isEqualTo("NONE");
  }

  @Test
  void startConnectRejectsPlatformWithoutProvider() {
    assertThatThrownBy(() -> service.startConnect(USER, USER, SocialPlatform.INSTAGRAM, null))
        .isInstanceOf(ApplicationException.class)
        .satisfies(thrown ->
            assertThat(((ApplicationException) thrown).code())
                .isEqualTo("OAUTH_PROVIDER_NOT_CONFIGURED"));
  }
}
