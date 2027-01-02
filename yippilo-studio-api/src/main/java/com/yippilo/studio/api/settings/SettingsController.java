package com.yippilo.studio.api.settings;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.settings.QualityGateSettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Configurable publication quality gate. */
@RestController
@RequestMapping("/api/v1/admin/settings/quality-gate")
@Tag(name = "Settings")
public class SettingsController {

  public record QualityGateResponse(boolean qualityGateEnabled) {

    public static QualityGateResponse from(
        QualityGateSettingsService.QualityGateSettings settings) {
      return new QualityGateResponse(settings.qualityGateEnabled());
    }
  }

  public record QualityGateRequest(Boolean enabled) {}

  private final QualityGateSettingsService settingsService;
  private final UserContextResolver contextResolver;

  public SettingsController(
      QualityGateSettingsService settingsService, UserContextResolver contextResolver) {
    this.settingsService = settingsService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "Current publication quality enforcement setting")
  public QualityGateResponse get(Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return QualityGateResponse.from(settingsService.get(context.userId()));
  }

  @PutMapping
  @Operation(summary = "Enable or disable publication quality enforcement")
  public QualityGateResponse update(
      @RequestBody QualityGateRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    if (body.enabled() == null) {
      throw com.yippilo.studio.application.shared.ApplicationException.validation(
          "INVALID_QUALITY_GATE_SETTING", "enabled is required.");
    }
    return QualityGateResponse.from(settingsService.update(context.userId(), body.enabled()));
  }
}
