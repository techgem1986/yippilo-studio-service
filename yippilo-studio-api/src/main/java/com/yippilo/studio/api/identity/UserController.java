package com.yippilo.studio.api.identity;

import static com.yippilo.studio.api.identity.IdentityDtos.UpdateProfileRequest;
import static com.yippilo.studio.api.identity.IdentityDtos.UserResponse;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.identity.AccountDeletionService;
import com.yippilo.studio.application.identity.IdentityService;
import com.yippilo.studio.application.shared.ApplicationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Profile and preference endpoints for the authenticated user (FR-AUTH-004). */
@RestController
@RequestMapping("/api/v1/users/me")
@Tag(name = "Auth")
public class UserController {

  private final IdentityService identityService;
  private final AccountDeletionService accountDeletionService;
  private final UserContextResolver contextResolver;

  public UserController(
      IdentityService identityService,
      AccountDeletionService accountDeletionService,
      UserContextResolver contextResolver) {
    this.identityService = identityService;
    this.accountDeletionService = accountDeletionService;
    this.contextResolver = contextResolver;
  }

  /** Body of the permanent account deletion request (password + typed confirmation). */
  public record DeleteAccountRequest(
      @jakarta.validation.constraints.NotBlank String password,
      @jakarta.validation.constraints.NotBlank String confirm) {}

  @GetMapping
  @Operation(summary = "Current user profile")
  public UserResponse me(Authentication authentication) {
    return UserResponse.from(identityService.profile(CurrentUser.require(authentication).userId()));
  }

  @PutMapping
  @Operation(summary = "Update display name, email or preferences")
  public UserResponse update(
      @Valid @RequestBody UpdateProfileRequest body, Authentication authentication) {
    return UserResponse.from(
        identityService.updateProfile(
            CurrentUser.require(authentication).userId(),
            body.displayName(),
            body.email(),
            body.preferences()));
  }

  @DeleteMapping
  @Operation(summary = "Permanently delete the current account and all of its content")
  public ResponseEntity<Void> deleteMe(
      @Valid @RequestBody DeleteAccountRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    if (identityService.hasFirebaseIdentity(context.userId())) {
      throw ApplicationException.conflict(
          "FIREBASE_DELETION_UNAVAILABLE",
          "Firebase account deletion is not yet available. Contact your studio administrator.");
    }
    accountDeletionService.deleteAccount(context.userId(), body.password(), body.confirm());
    return ResponseEntity.noContent().build();
  }
}
