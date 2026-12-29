package com.yippilo.studio.application.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.OAuthState;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.application.social.port.SocialOAuthProvider.OAuthAccountInfo;
import com.yippilo.studio.application.social.port.SocialOAuthProvider.OAuthProviderException;
import com.yippilo.studio.application.social.port.SocialOAuthProvider.OAuthTokenResponse;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.social.AuthorizationStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * FR-SOC-010/011: a completed connection stores the access token encrypted for every platform, and
 * a refresh token (Google offline access) for YouTube only — Meta long-lived tokens are re-acquired
 * by reconnecting, so no second copy of the secret is persisted.
 */
class SocialAccountCallbackTest {

  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private static final UUID WORKSPACE = new UUID(0, 1);
  private static final UUID USER = new UUID(0, 2);
  private static final UUID ACCOUNT_ID = new UUID(0, 9);

  private SocialAccountRepository repository;
  private SocialOAuthProvider google;
  private SocialOAuthProvider meta;
  private SocialAccountService service;

  private static TransactionRunner directTransactions() {
    return new TransactionRunner() {
      @Override
      public <T> T inTransaction(Supplier<T> work) {
        return work.get();
      }
    };
  }

  @BeforeEach
  void setUp() {
    repository = mock(SocialAccountRepository.class);
    when(repository.findByExternal(any(), any(), any())).thenReturn(Optional.empty());
    when(repository.upsert(any())).thenAnswer(invocation -> invocation.getArgument(0));

    google = mock(SocialOAuthProvider.class);
    when(google.platforms()).thenReturn(List.of(SocialPlatform.YOUTUBE));
    meta = mock(SocialOAuthProvider.class);
    when(meta.platforms()).thenReturn(List.of(SocialPlatform.FACEBOOK, SocialPlatform.INSTAGRAM));

    for (SocialOAuthProvider candidate : List.of(google, meta)) {
      when(candidate.exchangeCode(any(), anyString(), any(), anyString()))
          .thenReturn(
              new OAuthTokenResponse(
                  "access-token",
                  "refresh-token",
                  NOW.plusSeconds(3600),
                  List.of("scope"),
                  "Bearer"));
      when(candidate.fetchAccount(any(), anyString()))
          .thenReturn(new OAuthAccountInfo("ext-1", "Demo account", "CHANNEL", List.of(), "ok"));
    }

    SocialTokenCipher tokenCipher = mock(SocialTokenCipher.class);
    when(tokenCipher.encrypt(any(), any(), anyString()))
        .thenAnswer(invocation ->
            new SocialTokenCipher.EncryptedSecret(
                ("enc:" + invocation.getArgument(2, String.class)).getBytes(StandardCharsets.UTF_8),
                "k1"));
    IdGenerator idGenerator = mock(IdGenerator.class);
    when(idGenerator.nextId()).thenReturn(ACCOUNT_ID);
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    service =
        new SocialAccountService(
            repository,
            new OAuthStateService(repository, idGenerator, clock),
            tokenCipher,
            List.of(google, meta),
            mock(WorkspaceService.class),
            mock(AuditPort.class),
            directTransactions(),
            idGenerator,
            clock,
            "http://localhost:8080");
  }

  private void pendingState(SocialPlatform platform) {
    OAuthState state =
        new OAuthState(
            "state-1",
            WORKSPACE,
            USER,
            platform,
            "verifier-1",
            "http://localhost:8080/api/v1/social/" + platform.wire() + "/callback",
            null,
            NOW.plusSeconds(600),
            NOW,
            NOW);
    when(repository.consumeOAuthState("state-1")).thenReturn(Optional.of(state));
  }

  @Test
  void storesTheEncryptedRefreshTokenForYouTubeOnly() {
    pendingState(SocialPlatform.YOUTUBE);

    service.completeCallback(SocialPlatform.YOUTUBE, "code-1", "state-1");

    ArgumentCaptor<SocialAccount> saved = ArgumentCaptor.forClass(SocialAccount.class);
    verify(repository).upsert(saved.capture());
    SocialAccount account = saved.getValue();
    assertThat(account.encryptedAccessToken())
        .isEqualTo("enc:access-token".getBytes(StandardCharsets.UTF_8));
    assertThat(account.encryptedRefreshToken()).isNotNull();
    assertThat(new String(account.encryptedRefreshToken(), StandardCharsets.UTF_8))
        .isEqualTo("enc:refresh-token");
  }

  @Test
  void doesNotPersistARefreshTokenForMetaPlatforms() {
    pendingState(SocialPlatform.FACEBOOK);

    service.completeCallback(SocialPlatform.FACEBOOK, "code-2", "state-1");

    ArgumentCaptor<SocialAccount> saved = ArgumentCaptor.forClass(SocialAccount.class);
    verify(repository).upsert(saved.capture());
    SocialAccount account = saved.getValue();
    assertThat(account.encryptedAccessToken())
        .isEqualTo("enc:access-token".getBytes(StandardCharsets.UTF_8));
    assertThat(account.encryptedRefreshToken()).isNull();
  }

  @Test
  void refreshingAMetaAccountWithoutARefreshTokenRequiresReconnect() {
    SocialAccount facebook =
        new SocialAccount(
            ACCOUNT_ID,
            WORKSPACE,
            SocialPlatform.FACEBOOK,
            "page-1",
            "Demo Page",
            "PAGE",
            AuthorizationStatus.EXPIRED,
            List.of("pages_manage_posts"),
            "enc:access-token".getBytes(StandardCharsets.UTF_8),
            null,
            "k1",
            NOW.minusSeconds(60),
            USER,
            null,
            NOW.minusSeconds(3600),
            NOW.minusSeconds(30));

    assertThatThrownBy(() -> service.refreshToken(facebook))
        .isInstanceOf(OAuthProviderException.class)
        .hasMessageContaining("reconnect");
    assertThat(SocialAccountService.keepsRefreshToken(SocialPlatform.YOUTUBE)).isTrue();
    assertThat(SocialAccountService.keepsRefreshToken(SocialPlatform.FACEBOOK)).isFalse();
    assertThat(SocialAccountService.keepsRefreshToken(SocialPlatform.INSTAGRAM)).isFalse();
  }
}
