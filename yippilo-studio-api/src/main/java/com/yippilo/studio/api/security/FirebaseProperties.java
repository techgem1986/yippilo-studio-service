package com.yippilo.studio.api.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Firebase sign-in settings. Verifying an ID token only needs the project ID (Google's signing
 * certificates are public), so no service account key is configured.
 */
@ConfigurationProperties(prefix = "firebase")
public record FirebaseProperties(String projectId, boolean enabled) {}