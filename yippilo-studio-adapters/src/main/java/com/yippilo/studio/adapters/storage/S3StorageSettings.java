package com.yippilo.studio.adapters.storage;

import java.net.URI;

/**
 * Connection settings for the S3-compatible object store (SeaweedFS in the local stack). The {@code
 * publicEndpoint} is used only for presigned URLs so a browser can reach the object store when the
 * application talks to it over an internal container hostname. Never log {@link #secretKey()}.
 */
public record S3StorageSettings(
    String endpoint,
    String publicEndpoint,
    String region,
    String accessKey,
    String secretKey,
    String bucket,
    boolean pathStyleAccess) {

  private static final String BUCKET_PATTERN = "[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]";

  public S3StorageSettings {
    endpoint = requireEndpoint(endpoint, "endpoint");
    publicEndpoint =
        publicEndpoint == null || publicEndpoint.isBlank()
            ? endpoint
            : requireEndpoint(publicEndpoint, "publicEndpoint");
    if (region == null || region.isBlank()) {
      throw new IllegalArgumentException("region is required");
    }
    region = region.trim();
    if (accessKey == null || accessKey.isBlank()) {
      throw new IllegalArgumentException("accessKey is required");
    }
    accessKey = accessKey.trim();
    if (secretKey == null || secretKey.isBlank()) {
      throw new IllegalArgumentException("secretKey is required");
    }
    if (bucket == null || !bucket.trim().matches(BUCKET_PATTERN)) {
      throw new IllegalArgumentException("bucket must be a valid S3 bucket name");
    }
    bucket = bucket.trim();
  }

  private static String requireEndpoint(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " is required");
    }
    String trimmed = value.trim();
    URI uri;
    try {
      uri = URI.create(trimmed);
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException(field + " must be a valid URL");
    }
    String scheme = uri.getScheme();
    if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
      throw new IllegalArgumentException(field + " must use http or https");
    }
    if (uri.getHost() == null || uri.getHost().isBlank()) {
      throw new IllegalArgumentException(field + " must include a host");
    }
    return trimmed;
  }

  @Override
  public String toString() {
    return "S3StorageSettings[endpoint="
        + endpoint
        + ", publicEndpoint="
        + publicEndpoint
        + ", region="
        + region
        + ", accessKey="
        + accessKey
        + ", secretKey=***, bucket="
        + bucket
        + ", pathStyleAccess="
        + pathStyleAccess
        + "]";
  }
}
