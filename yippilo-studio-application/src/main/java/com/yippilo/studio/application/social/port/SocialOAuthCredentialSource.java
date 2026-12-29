package com.yippilo.studio.application.social.port;

import java.util.Optional;

/**
 * Deployment-level OAuth app credentials (environment variables / properties). When present they
 * take precedence over the admin-managed app settings, so a hosted multi-tenant deployment can lock
 * the platform OAuth app and tenants cannot change it.
 */
public interface SocialOAuthCredentialSource {

  /** Credentials configured for the deployment, empty when the provider is left to the app. */
  Optional<OAuthAppCredentials> resolve(String provider);
}
