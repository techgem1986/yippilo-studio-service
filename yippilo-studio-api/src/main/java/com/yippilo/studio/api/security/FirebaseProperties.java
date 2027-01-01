package com.yippilo.studio.api.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Firebase configuration properties. The service account JSON can be supplied either as a file
 * path ({@code firebase.service-account-path}) or inline JSON ({@code
 * firebase.service-account-json}). Exactly one must be set for Firebase Admin to initialize.
 */
@ConfigurationProperties(prefix = "firebase")
public record FirebaseProperties(
    String projectId,
    String serviceAccountPath,
    String serviceAccountJson,
    boolean enabled) {}