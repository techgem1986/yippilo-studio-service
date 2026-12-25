package com.yippilo.studio.api.system;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public diagnostics endpoint used for readiness smoke checks and HTTP-mode connectivity. */
@RestController
@RequestMapping("/api/v1/system")
@Tag(name = "System", description = "Runtime diagnostics")
public class SystemController {

  private final Environment environment;
  private final Clock clock;
  private final String version;

  public SystemController(
      Environment environment,
      Clock clock,
      @Value("${yippilo.build.version:0.1.0-SNAPSHOT}") String version) {
    this.environment = environment;
    this.clock = clock;
    this.version = version;
  }

  @GetMapping("/info")
  @Operation(summary = "Report service identity, runtime role and profile information")
  public SystemInfoResponse info(Authentication authentication) {
    String role = environment.getProperty("yippilo.runtime.role", "local").toUpperCase(Locale.ROOT);
    List<String> profiles = Arrays.stream(environment.getActiveProfiles()).toList();
    boolean authenticated =
        authentication != null
            && authentication.isAuthenticated()
            && !(authentication instanceof AnonymousAuthenticationToken);
    return new SystemInfoResponse(
        "yippilo-studio-service", version, "v1", role, profiles, authenticated, Instant.now(clock));
  }
}
