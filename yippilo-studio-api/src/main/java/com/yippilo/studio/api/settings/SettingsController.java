package com.yippilo.studio.api.settings;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.settings.DevelopmentResetService;
import com.yippilo.studio.application.settings.SystemSettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Runtime settings and the development-only seeded-data reset (T072, OpenAPI Settings). */
@RestController
@RequestMapping({"/api/v1/admin/settings", "/api/v1/settings"})
@Tag(name = "Settings")
public class SettingsController {

  /** Settings payload; only {@code aiBillingMode} is writable at runtime. */
  public record SettingsResponse(
      String encryptionKeyVersion,
      int renderWorkerConcurrency,
      String aiBillingMode,
      String videoRenderer,
      String storageBucket,
      String apiMode,
      boolean qualityGateEnabled) {

    public static SettingsResponse from(SystemSettingsService.SettingsView view) {
      return new SettingsResponse(
          view.encryptionKeyVersion(),
          view.renderWorkerConcurrency(),
          view.aiBillingMode(),
          view.videoRenderer(),
          view.storageBucket(),
          view.apiMode(),
          view.qualityGateEnabled());
    }
  }

  public record SettingsRequest(String aiBillingMode) {}

  public record QualityGateRequest(Boolean enabled) {}

  private final SystemSettingsService settingsService;
  private final DevelopmentResetService resetService;
  private final UserContextResolver contextResolver;

  public SettingsController(
      SystemSettingsService settingsService,
      DevelopmentResetService resetService,
      UserContextResolver contextResolver) {
    this.settingsService = settingsService;
    this.resetService = resetService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "Runtime settings (renderer, billing mode, storage bucket, key version)")
  public SettingsResponse get(Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return SettingsResponse.from(settingsService.get(context.userId(), context.userId()));
  }

  @PutMapping
  @Operation(summary = "Update runtime settings (AI billing mode; no secrets)")
  public SettingsResponse update(
      @RequestBody SettingsRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return SettingsResponse.from(
        settingsService.updateAiBillingMode(
            context.userId(), context.userId(), body.aiBillingMode()));
  }

  @PutMapping("/quality-gate")
  @Operation(summary = "Enable or disable publication quality enforcement")
  public SettingsResponse updateQualityGate(
      @RequestBody QualityGateRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    if (body.enabled() == null) {
      throw com.yippilo.studio.application.shared.ApplicationException.validation(
          "INVALID_QUALITY_GATE_SETTING", "enabled is required.");
    }
    return SettingsResponse.from(
        settingsService.updateQualityGate(context.userId(), body.enabled()));
  }

  @PostMapping("/reset")
  @Operation(summary = "Reset seeded data (development/test profiles only)")
  public ResponseEntity<Void> reset(Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    resetService.reset(context.userId(), context.userId());
    return ResponseEntity.noContent().build();
  }
}
