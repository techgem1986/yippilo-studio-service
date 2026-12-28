package com.yippilo.studio.application.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.social.port.OAuthState;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OAuthStateServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-26T10:00:00Z");
  private static final UUID WORKSPACE = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();

  private SocialAccountRepository repository;
  private OAuthStateService service;

  @BeforeEach
  void setUp() {
    repository = mock(SocialAccountRepository.class);
    service =
        new OAuthStateService(
            repository, mock(IdGenerator.class), Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void createsPkceStateAndRejectsReuseExpiredOrMismatchedPlatform() {
    OAuthStateService.CreatedState created =
        service.create(WORKSPACE, USER, SocialPlatform.YOUTUBE, "http://localhost:8080/cb");
    assertThat(created.state()).isNotBlank();
    assertThat(created.codeVerifier()).isNotBlank();
    assertThat(created.codeChallenge()).isNotBlank().isNotEqualTo(created.codeVerifier());
    assertThat(created.expiresAt()).isEqualTo(NOW.plus(OAuthStateService.STATE_TTL));
    verify(repository).insertOAuthState(any());

    when(repository.consumeOAuthState(anyString())).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.consume("unknown", SocialPlatform.YOUTUBE))
        .isInstanceOf(ApplicationException.class)
        .extracting(e -> ((ApplicationException) e).code())
        .isEqualTo("OAUTH_STATE_INVALID");

    OAuthState valid =
        new OAuthState(
            "state-1",
            WORKSPACE,
            USER,
            SocialPlatform.YOUTUBE,
            "verifier",
            "uri",
            null,
            NOW.plusSeconds(60),
            null,
            NOW);
    when(repository.consumeOAuthState("state-1")).thenReturn(Optional.of(valid));
    assertThat(service.consume("state-1", SocialPlatform.YOUTUBE)).isEqualTo(valid);
    assertThatThrownBy(() -> service.consume("state-1", SocialPlatform.FACEBOOK))
        .isInstanceOf(ApplicationException.class)
        .extracting(e -> ((ApplicationException) e).code())
        .isEqualTo("OAUTH_PLATFORM_MISMATCH");

    OAuthState expired =
        new OAuthState(
            "state-2",
            WORKSPACE,
            USER,
            SocialPlatform.YOUTUBE,
            "verifier",
            "uri",
            null,
            NOW.minusSeconds(1),
            null,
            NOW);
    when(repository.consumeOAuthState("state-2")).thenReturn(Optional.of(expired));
    assertThatThrownBy(() -> service.consume("state-2", SocialPlatform.YOUTUBE))
        .isInstanceOf(ApplicationException.class)
        .extracting(e -> ((ApplicationException) e).code())
        .isEqualTo("OAUTH_STATE_EXPIRED");
  }

  @Test
  void codeChallengeIsDeterministicS256() {
    String challenge = OAuthStateService.codeChallenge("abc123");
    assertThat(challenge).isEqualTo(OAuthStateService.codeChallenge("abc123"));
    assertThat(challenge).hasSize(43).doesNotContain("=");
  }
}
