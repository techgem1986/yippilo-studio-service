package com.yippilo.studio.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.yippilo.studio.application.identity.AuthenticatedUser;
import com.yippilo.studio.application.identity.port.UserRepository;
import com.yippilo.studio.domain.identity.UserRole;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.identity.UserStatus;
import jakarta.servlet.FilterChain;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class FirebaseSessionFilterTest {
  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void invalidatesLocalSessionsWhenFirebaseIsEnabled() throws Exception {
    UserRepository users = mock(UserRepository.class);
    UUID id = UUID.randomUUID();
    var principal = new AuthenticatedUser(id, "user@example.com", "User", UserRole.ADMIN);
    SecurityContextHolder.getContext().setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(principal, null, java.util.List.of()));
    MockHttpServletRequest request = new MockHttpServletRequest();
    MockHttpSession session = (MockHttpSession) request.getSession();
    FilterChain chain = mock(FilterChain.class);

    new FirebaseSessionFilter(new FirebaseProperties("project", "", "", true), users)
        .doFilter(request, new MockHttpServletResponse(), chain);

    assertThat(session.isInvalid()).isTrue();
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    verify(chain).doFilter(any(), any());
  }

  @Test
  void invalidatesDisabledFirebaseUsers() throws Exception {
    UserRepository users = mock(UserRepository.class);
    UUID id = UUID.randomUUID();
    Instant now = Instant.now();
    var principal = new AuthenticatedUser(id, "user@example.com", "User", UserRole.MEMBER);
    var disabled = new UserAccount(id, "user@example.com", "[firebase]", "User", UserRole.MEMBER,
        UserStatus.DISABLED, true, Map.of(), 0, null, now, now);
    when(users.hasFirebaseIdentity(id)).thenReturn(true);
    when(users.findById(id)).thenReturn(Optional.of(disabled));
    SecurityContextHolder.getContext().setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(principal, null, java.util.List.of()));
    MockHttpServletRequest request = new MockHttpServletRequest();
    MockHttpSession session = (MockHttpSession) request.getSession();

    new FirebaseSessionFilter(new FirebaseProperties("project", "", "", true), users)
        .doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

    assertThat(session.isInvalid()).isTrue();
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
  }
}
