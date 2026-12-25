package com.yippilo.studio.application.provider.port;

import java.net.URI;

/**
 * SSRF protection for provider base URLs (SRS §10.2). Registration-time validation performs syntax
 * and literal-host checks; call-time validation resolves DNS and rejects non-public addresses to
 * defeat DNS rebinding. Loopback endpoints are only allowed when explicitly enabled by the
 * development-only local-model profile (or the test profile).
 */
public interface EndpointGuard {

  /** Validates a provider base URL before it is stored or updated. */
  void validateRegistration(URI endpoint);

  /** Validates a provider base URL immediately before an outbound call. */
  void validateForCall(URI endpoint);
}
