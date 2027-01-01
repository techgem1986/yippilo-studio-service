package com.yippilo.studio.api.identity;

import static com.yippilo.studio.api.identity.IdentityDtos.SessionResponse;

import com.yippilo.studio.api.security.FirebaseTokenService;
import com.yippilo.studio.application.identity.AuthenticatedUser;
import com.yippilo.studio.application.identity.IdentityService;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.identity.UserAccount;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Firebase authentication endpoint. The client signs in via the Firebase SDK and sends the
 * resulting ID token here; the server verifies it with Firebase Admin, finds or creates the
 * corresponding Yippilo account, and establishes a normal {@code YIPPILO_SESSION} cookie so the
 * rest of the API continues to work unchanged.
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth")
public class FirebaseAuthController {

  private final IdentityService identityService;
  private final FirebaseTokenService firebaseTokenService;
  private final SecurityContextRepository securityContextRepository;
  private final Clock clock;

  public FirebaseAuthController(
      IdentityService identityService,
      FirebaseTokenService firebaseTokenService,
      SecurityContextRepository securityContextRepository,
      Clock clock) {
    this.identityService = identityService;
    this.firebaseTokenService = firebaseTokenService;
    this.securityContextRepository = securityContextRepository;
    this.clock = clock;
  }

  @PostMapping("/firebase-login")
  @Operation(summary = "Sign in with a Firebase ID token")
  public SessionResponse firebaseLogin(
      @Valid @RequestBody FirebaseLoginRequest body,
      HttpServletRequest request,
      HttpServletResponse response,
      org.springframework.security.web.csrf.CsrfToken csrfToken) {

    com.google.firebase.auth.FirebaseToken decoded;
    try {
      decoded = firebaseTokenService.verifyIdToken(body.idToken());
    } catch (FirebaseTokenService.FirebaseTokenVerificationException ex) {
      throw ApplicationException.unauthorized(ex.code(), ex.getMessage());
    }

    String email = decoded.getEmail();
    if (email == null || email.isBlank()) {
      throw ApplicationException.unauthorized("NO_EMAIL", "Firebase account has no email address.");
    }

    if (!decoded.isEmailVerified()) {
      throw ApplicationException.unauthorized(
          "EMAIL_NOT_VERIFIED", "Verify your email address before signing in.");
    }

    UserAccount account =
        identityService.findOrCreateFromFirebase(decoded.getUid(), email, decoded.getName());

    HttpSession existing = request.getSession(false);
    if (existing != null) {
      request.changeSessionId();
    } else {
      request.getSession(true);
    }

    AuthenticatedUser principal = AuthenticatedUser.from(account);
    var authentication =
        UsernamePasswordAuthenticationToken.authenticated(
            principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + account.role().name())));
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(authentication);
    SecurityContextHolder.setContext(context);
    securityContextRepository.saveContext(context, request, response);

    HttpSession session = request.getSession(true);
    Instant expiresAt = Instant.now(clock).plusSeconds(session.getMaxInactiveInterval());
    return new SessionResponse(
        true, IdentityDtos.UserResponse.from(account), csrfToken.getToken(), expiresAt);
  }

  /** Request body for Firebase login. */
  public record FirebaseLoginRequest(@jakarta.validation.constraints.NotBlank String idToken) {}
}