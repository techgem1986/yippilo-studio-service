package com.yippilo.studio.api.identity;

import com.yippilo.studio.domain.identity.UserAccount;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Request/response DTOs for auth, profile and session endpoints. */
public final class IdentityDtos {

  private IdentityDtos() {}

  public record LoginRequest(
      @NotBlank @Email @Size(max = 320) String email, @NotBlank @Size(max = 200) String password) {}

  public record RegisterRequest(
      @NotBlank @Email @Size(max = 320) String email,
      @NotBlank @Size(min = 10, max = 200) String password,
      @NotBlank @Size(max = 120) String displayName) {}

  public record TokenRequest(@NotBlank String token) {}

  public record EmailRequest(@NotBlank @Email @Size(max = 320) String email) {}

  public record PasswordResetConfirmRequest(
      @NotBlank String token, @NotBlank @Size(min = 10, max = 200) String newPassword) {}

  public record UpdateProfileRequest(
      @Size(min = 1, max = 120) String displayName,
      @Email @Size(max = 320) String email,
      Map<String, Object> preferences) {}

  public record UserResponse(
      UUID id,
      String email,
      String displayName,
      String role,
      String status,
      boolean emailVerified,
      Map<String, Object> preferences,
      Instant createdAt) {

    public static UserResponse from(UserAccount account) {
      return new UserResponse(
          account.id(),
          account.email(),
          account.displayName(),
          account.role().name(),
          account.status().name(),
          account.emailVerified(),
          account.preferences(),
          account.createdAt());
    }
  }

  public record SessionResponse(
      boolean authenticated,
      UserResponse user,
      UUID activeWorkspaceId,
      String csrfToken,
      Instant sessionExpiresAt) {}
}
