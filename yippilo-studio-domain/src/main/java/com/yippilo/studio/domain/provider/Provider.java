package com.yippilo.studio.domain.provider;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A registered AI provider entry owned by one workspace (SRS §6.2 ai_providers, FR-WS-004). Every
 * workspace keeps its own provider registry with its own health snapshot, credentials and models,
 * so one workspace never observes another workspace's providers. Network-level SSRF checks happen
 * in the application layer via the endpoint guard; this type only enforces structural invariants.
 */
public record Provider(
    UUID id,
    UUID workspaceId,
    String providerCode,
    String providerName,
    String vendor,
    String baseUrl,
    AuthType authType,
    boolean enabled,
    boolean customEndpoint,
    List<Capability> supportedCapabilities,
    HealthStatus health,
    Integer healthLatencyMs,
    Instant healthCheckedAt,
    String healthDetail,
    Instant createdAt) {

  public static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9_]{2,64}$");

  public Provider {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    if (providerCode == null || !CODE_PATTERN.matcher(providerCode).matches()) {
      throw new IllegalArgumentException("providerCode must match ^[a-z0-9_]{2,64}$");
    }
    if (providerName == null || providerName.isBlank() || providerName.trim().length() > 120) {
      throw new IllegalArgumentException("providerName must be 1..120 characters");
    }
    providerName = providerName.trim();
    vendor = vendor == null ? "" : vendor.trim();
    if (vendor.length() > 120) {
      throw new IllegalArgumentException("vendor must be at most 120 characters");
    }
    baseUrl = requireHttpUrl(baseUrl);
    Objects.requireNonNull(authType, "authType");
    if (supportedCapabilities == null) {
      throw new IllegalArgumentException("supportedCapabilities must not be null");
    }
    supportedCapabilities = List.copyOf(supportedCapabilities.stream().distinct().toList());
    Objects.requireNonNull(health, "health");
    if (healthLatencyMs != null && healthLatencyMs < 0) {
      throw new IllegalArgumentException("healthLatencyMs must be >= 0");
    }
    if (healthDetail != null && healthDetail.length() > 500) {
      healthDetail = healthDetail.substring(0, 500);
    }
    Objects.requireNonNull(createdAt, "createdAt");
  }

  private static String requireHttpUrl(String value) {
    if (value == null || value.isBlank() || value.length() > 2048) {
      throw new IllegalArgumentException("baseUrl must be 1..2048 characters");
    }
    String trimmed = value.trim();
    URI uri;
    try {
      uri = URI.create(trimmed);
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("baseUrl must be a valid URL");
    }
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null) {
      throw new IllegalArgumentException("baseUrl must be an absolute http(s) URL");
    }
    if (trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    return trimmed;
  }

  public boolean supports(Capability capability) {
    return supportedCapabilities.contains(capability);
  }

  public Provider withBaseUrl(String newBaseUrl, Instant now) {
    return new Provider(
        id,
        workspaceId,
        providerCode,
        providerName,
        vendor,
        newBaseUrl,
        authType,
        enabled,
        customEndpoint,
        supportedCapabilities,
        HealthStatus.UNKNOWN,
        null,
        null,
        null,
        createdAt);
  }

  public Provider withProviderName(String newProviderName) {
    return new Provider(
        id,
        workspaceId,
        providerCode,
        newProviderName,
        vendor,
        baseUrl,
        authType,
        enabled,
        customEndpoint,
        supportedCapabilities,
        health,
        healthLatencyMs,
        healthCheckedAt,
        healthDetail,
        createdAt);
  }

  public Provider withEnabled(boolean newEnabled) {
    return new Provider(
        id,
        workspaceId,
        providerCode,
        providerName,
        vendor,
        baseUrl,
        authType,
        newEnabled,
        customEndpoint,
        supportedCapabilities,
        health,
        healthLatencyMs,
        healthCheckedAt,
        healthDetail,
        createdAt);
  }

  public Provider withHealth(
      HealthStatus newHealth, Integer latencyMs, Instant checkedAt, String detail) {
    return new Provider(
        id,
        workspaceId,
        providerCode,
        providerName,
        vendor,
        baseUrl,
        authType,
        enabled,
        customEndpoint,
        supportedCapabilities,
        newHealth,
        latencyMs,
        checkedAt,
        detail,
        createdAt);
  }
}
