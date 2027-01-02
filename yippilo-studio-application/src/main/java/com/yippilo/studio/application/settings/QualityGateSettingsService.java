package com.yippilo.studio.application.settings;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.settings.port.SettingsRepository;
import java.util.UUID;

/** Administrator-controlled setting for publication quality enforcement. */
public final class QualityGateSettingsService {

  public record QualityGateSettings(boolean qualityGateEnabled) {}

  public static final String QUALITY_GATE_KEY = "quality.gateEnabled";

  private final SettingsRepository repository;
  private final AdminGuard adminGuard;
  private final boolean defaultEnabled;

  public QualityGateSettingsService(
      SettingsRepository repository, AdminGuard adminGuard, boolean defaultEnabled) {
    this.repository = repository;
    this.adminGuard = adminGuard;
    this.defaultEnabled = defaultEnabled;
  }

  public boolean qualityGateEnabled() {
    return repository
        .find(QUALITY_GATE_KEY)
        .map(value -> {
          if ("true".equals(value)) return true;
          if ("false".equals(value)) return false;
          throw new IllegalStateException("Invalid stored quality gate setting");
        })
        .orElse(defaultEnabled);
  }

  public QualityGateSettings get(UUID actorUserId) {
    adminGuard.requireAdmin(actorUserId);
    return new QualityGateSettings(qualityGateEnabled());
  }

  public QualityGateSettings update(UUID actorUserId, boolean enabled) {
    adminGuard.requireAdmin(actorUserId);
    repository.save(QUALITY_GATE_KEY, Boolean.toString(enabled));
    return new QualityGateSettings(qualityGateEnabled());
  }
}
