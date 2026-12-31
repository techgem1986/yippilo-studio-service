package com.yippilo.studio.application.settings;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.settings.port.DevelopmentResetPort;
import com.yippilo.studio.application.shared.ApplicationException;
import java.util.UUID;

/**
 * Development-only seeded-data reset (T072). Disabled unless the running profile is a development
 * or test profile; when disabled the endpoint answers 404 so the capability never exists in a
 * production-like deployment.
 */
public final class DevelopmentResetService {

  private final DevelopmentResetPort resetPort;
  private final AdminGuard adminGuard;
  private final boolean enabled;

  public DevelopmentResetService(
      DevelopmentResetPort resetPort, AdminGuard adminGuard, boolean enabled) {
    this.resetPort = resetPort;
    this.adminGuard = adminGuard;
    this.enabled = enabled;
  }

  public boolean enabled() {
    return enabled;
  }

  /** Resets user content (ADMIN only). */
  public DevelopmentResetPort.ResetSummary reset(UUID actorUserId, UUID userId) {
    if (!enabled) {
      throw ApplicationException.notFound(
          "RESET_NOT_AVAILABLE", "Seeded-data reset is only available in development profiles.");
    }
    adminGuard.requireAdmin(actorUserId);
    return resetPort.resetUser(actorUserId);
  }
}
