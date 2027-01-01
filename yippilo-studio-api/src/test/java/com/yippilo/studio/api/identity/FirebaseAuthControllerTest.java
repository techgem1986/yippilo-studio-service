package com.yippilo.studio.api.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.google.firebase.auth.FirebaseToken;
import com.yippilo.studio.api.security.FirebaseTokenService;
import com.yippilo.studio.application.identity.IdentityService;
import com.yippilo.studio.application.shared.ApplicationException;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.DefaultCsrfToken;

class FirebaseAuthControllerTest {
  @Test
  void rejectsUnverifiedEmailBeforeResolvingAccount() {
    var identities = mock(IdentityService.class);
    var tokens = mock(FirebaseTokenService.class);
    var decoded = mock(FirebaseToken.class);
    when(tokens.verifyIdToken("token")).thenReturn(decoded);
    when(decoded.getEmail()).thenReturn("user@example.com");
    when(decoded.isEmailVerified()).thenReturn(false);
    var controller = new FirebaseAuthController(identities, tokens,
        mock(SecurityContextRepository.class), Clock.systemUTC());

    assertThatThrownBy(() -> controller.firebaseLogin(
        new FirebaseAuthController.FirebaseLoginRequest("token"),
        new MockHttpServletRequest(), new MockHttpServletResponse(),
        new DefaultCsrfToken("header", "parameter", "token")))
        .isInstanceOfSatisfying(ApplicationException.class,
            ex -> assertThat(ex.code()).isEqualTo("EMAIL_NOT_VERIFIED"));
    verifyNoInteractions(identities);
  }
}
