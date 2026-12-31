package com.yippilo.studio.application.settings;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.settings.port.SettingsRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import java.util.Locale;
import java.util.UUID;

/**
 * Runtime settings (T072, OpenAPI SystemSettings). Read-only values come from the running
 * configuration; only the AI billing mode is a persisted, administrator-controlled override (no
 * secrets are ever returned or accepted here).
 */
public final class SystemSettingsService {

  /** Safe, secret-free runtime settings view. */
  public record SettingsView(
      String encryptionKeyVersion,
      int renderWorkerConcurrency,
      String aiBillingMode,
      String videoRenderer,
      String storageBucket,
      String apiMode) {}

  private static final String AI_BILLING_MODE_KEY = "billing.aiBillingMode";

  private final SettingsRepository repository;
  private final AdminGuard adminGuard;
  private final String encryptionKeyVersion;
  private final int renderWorkerConcurrency;
  private final String storageBucket;
  private final String apiMode;
  private final String defaultAiBillingMode;

  public SystemSettingsService(
      SettingsRepository repository,
      AdminGuard adminGuard,
      String encryptionKeyVersion,
      int renderWorkerConcurrency,
      String storageBucket,
      String apiMode,
      String defaultAiBillingMode) {
    this.repository = repository;
    this.adminGuard = adminGuard;
    this.encryptionKeyVersion = encryptionKeyVersion;
    this.renderWorkerConcurrency = renderWorkerConcurrency;
    this.storageBucket = storageBucket;
    this.apiMode = apiMode;
    this.defaultAiBillingMode = defaultAiBillingMode;
  }

  public SettingsView get(UUID actorUserId, UUID userId) {
    adminGuard.requireAdmin(actorUserId);
    return view();
  }

  /** Updates the AI billing mode (user administrators only). */
  public SettingsView updateAiBillingMode(UUID actorUserId, UUID userId, String aiBillingMode) {
    adminGuard.requireAdmin(actorUserId);
    String normalized = aiBillingMode == null ? "" : aiBillingMode.trim().toUpperCase(Locale.ROOT);
    if (!normalized.equals("HYBRID") && !normalized.equals("BYOK_ONLY")) {
      throw ApplicationException.validation(
          "INVALID_AI_BILLING_MODE", "aiBillingMode must be HYBRID or BYOK_ONLY.");
    }
    repository.save(AI_BILLING_MODE_KEY, "\"" + normalized + "\"");
    return view();
  }

  private SettingsView view() {
    String mode =
        repository
            .find(AI_BILLING_MODE_KEY)
            .map(value -> value.replace("\"", "").trim().toUpperCase(Locale.ROOT))
            .filter(value -> value.equals("HYBRID") || value.equals("BYOK_ONLY"))
            .orElse(defaultAiBillingMode);
    return new SettingsView(
        encryptionKeyVersion, renderWorkerConcurrency, mode, "FFMPEG", storageBucket, apiMode);
  }
}
