package com.yippilo.studio.api.identity;

import static com.yippilo.studio.api.identity.IdentityDtos.UpdateProfileRequest;
import static com.yippilo.studio.api.identity.IdentityDtos.UserResponse;

import com.yippilo.studio.application.identity.IdentityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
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

  public UserController(IdentityService identityService) {
    this.identityService = identityService;
  }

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
}
