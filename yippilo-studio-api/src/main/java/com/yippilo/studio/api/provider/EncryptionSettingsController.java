package com.yippilo.studio.api.provider;

import static com.yippilo.studio.api.provider.ProviderDtos.KeyRotationResponse;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.provider.EncryptionRotationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Credential key-rotation endpoint (FR-AI-003, SRS §10.1). Phase 9 extends settings further. */
@RestController
@RequestMapping("/api/v1/settings/encryption")
@Tag(name = "Settings")
public class EncryptionSettingsController {

  private final EncryptionRotationService rotationService;
  private final WorkspaceContextResolver contextResolver;

  public EncryptionSettingsController(
      EncryptionRotationService rotationService, WorkspaceContextResolver contextResolver) {
    this.rotationService = rotationService;
    this.contextResolver = contextResolver;
  }

  @PostMapping("/rotate")
  @Operation(summary = "Re-encrypt workspace credentials under the active master key version")
  public KeyRotationResponse rotate(Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return KeyRotationResponse.from(
        rotationService.rotate(context.userId(), context.workspaceId()));
  }
}
