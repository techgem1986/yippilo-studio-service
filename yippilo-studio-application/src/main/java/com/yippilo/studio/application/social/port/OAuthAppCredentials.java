package com.yippilo.studio.application.social.port;

/**
 * Client id + secret of a provider OAuth developer app (created once in the Google Cloud / Meta
 * developer console — it cannot be obtained from a user's consent flow). The secret never leaves
 * the server and is never returned to API clients.
 */
public record OAuthAppCredentials(String clientId, String clientSecret) {

  /** True when both values are present, so an authorization redirect can be built. */
  public boolean complete() {
    return clientId != null
        && !clientId.isBlank()
        && clientSecret != null
        && !clientSecret.isBlank();
  }
}
