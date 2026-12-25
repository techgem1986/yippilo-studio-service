package com.yippilo.studio.api.system;

import java.time.Instant;
import java.util.List;

/** Public runtime diagnostics used by the SPA to verify HTTP-mode connectivity. */
public record SystemInfoResponse(
    String service,
    String version,
    String apiVersion,
    String runtimeRole,
    List<String> activeProfiles,
    boolean authenticated,
    Instant serverTime) {}
