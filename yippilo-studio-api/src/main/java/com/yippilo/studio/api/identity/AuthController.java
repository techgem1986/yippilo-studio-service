package com.yippilo.studio.api.identity;

import static com.yippilo.studio.api.identity.IdentityDtos.EmailRequest;
import static com.yippilo.studio.api.identity.IdentityDtos.LoginRequest;
import static com.yippilo.studio.api.identity.IdentityDtos.PasswordResetConfirmRequest;
import static com.yippilo.studio.api.identity.IdentityDtos.RegisterRequest;
import static com.yippilo.studio.api.identity.IdentityDtos.SessionResponse;
import static com.yippilo.studio.api.identity.IdentityDtos.TokenRequest;
import static com.yippilo.studio.api.identity.IdentityDtos.UserResponse;

import com.yippilo.studio.application.identity.AuthenticatedUser;
import com.yippilo.studio.application.identity.IdentityService;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.identity.UserAccount;
import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Session, login/logout, controlled registration, verification and recovery endpoints. */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth")
public class AuthController {

  public static final String ACTIVE_WORKSPACE_ATTRIBUTE = "yippilo.activeWorkspaceId";

  private final IdentityService identityService;
  private final WorkspaceService workspaceService;
  private final SecurityContextRepository securityContextRepository;
  private final Clock clock;

  public AuthController(
      IdentityService identityService,
      WorkspaceService workspaceService,
      SecurityContextRepository securityContextRepository,
      Clock clock) {
    this.identityService = identityService;
    this.workspaceService = workspaceService;
    this.securityContextRepository = securityContextRepository;
    this.clock = clock;
  }

  @GetMapping("/session")
  @Operation(summary = "Current session, user and CSRF token (issues the XSRF-TOKEN cookie)")
  public SessionResponse session(
      HttpServletRequest request, CsrfToken csrfToken, Authentication authentication) {
    HttpSession session = request.getSession(false);
    AuthenticatedUser principal = CurrentUser.orNull(authentication);
    UserResponse user =
        principal == null ? null : UserResponse.from(identityService.profile(principal.userId()));
    UUID activeWorkspaceId = null;
    Instant expiresAt = null;
    if (session != null) {
      expiresAt = Instant.now(clock).plusSeconds(session.getMaxInactiveInterval());
      Object value = session.getAttribute(ACTIVE_WORKSPACE_ATTRIBUTE);
      if (value instanceof UUID workspaceId) {
        activeWorkspaceId = workspaceId;
      }
    }
    return new SessionResponse(
        principal != null, user, activeWorkspaceId, csrfToken.getToken(), expiresAt);
  }

  @PostMapping("/login")
  @Operation(summary = "Authenticate with email and password")
  public SessionResponse login(
      @Valid @RequestBody LoginRequest body,
      HttpServletRequest request,
      HttpServletResponse response,
      CsrfToken csrfToken) {
    UserAccount account = identityService.authenticate(body.email(), body.password());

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

    PageResult<WorkspaceView> workspaces = workspaceService.listForUser(account.id(), 0, 1);
    UUID activeWorkspaceId =
        workspaces.items().isEmpty() ? null : workspaces.items().get(0).workspace().id();
    HttpSession session = request.getSession(true);
    if (activeWorkspaceId != null) {
      session.setAttribute(ACTIVE_WORKSPACE_ATTRIBUTE, activeWorkspaceId);
    }
    Instant expiresAt = Instant.now(clock).plusSeconds(session.getMaxInactiveInterval());
    return new SessionResponse(
        true, UserResponse.from(account), activeWorkspaceId, csrfToken.getToken(), expiresAt);
  }

  @PostMapping("/logout")
  @Operation(summary = "Invalidate the current session")
  public ResponseEntity<Void> logout(HttpServletRequest request) {
    HttpSession session = request.getSession(false);
    if (session != null) {
      session.invalidate();
    }
    SecurityContextHolder.clearContext();
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/register")
  @Operation(summary = "Controlled registration (disabled unless configuration enables it)")
  public ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest body) {
    UserAccount account =
        identityService.register(body.email(), body.password(), body.displayName());
    return ResponseEntity.status(HttpStatus.CREATED).body(UserResponse.from(account));
  }

  @PostMapping("/verify-email")
  @Operation(summary = "Confirm an email verification token")
  public ResponseEntity<Void> verifyEmail(@Valid @RequestBody TokenRequest body) {
    identityService.verifyEmail(body.token());
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/password-reset/request")
  @Operation(summary = "Request a password reset (never reveals whether an account exists)")
  public ResponseEntity<Void> requestPasswordReset(@Valid @RequestBody EmailRequest body) {
    identityService.requestPasswordReset(body.email());
    return ResponseEntity.accepted().build();
  }

  @PostMapping("/password-reset/confirm")
  @Operation(summary = "Complete a password reset and revoke existing sessions")
  public ResponseEntity<Void> confirmPasswordReset(
      @Valid @RequestBody PasswordResetConfirmRequest body) {
    identityService.confirmPasswordReset(body.token(), body.newPassword());
    return ResponseEntity.noContent().build();
  }
}
