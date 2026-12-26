package com.yippilo.studio.boot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** S3-compatible object storage settings (SeaweedFS S3 gateway in the local stack). */
@ConfigurationProperties(prefix = "yippilo.storage")
public class StorageProperties {

  /** Endpoint the application uses for S3 API calls (may be an internal container hostname). */
  private String endpoint = "http://localhost:8333";

  /**
   * Endpoint used in presigned URLs so the browser can reach the object store; defaults to
   * endpoint.
   */
  private String publicEndpoint = "";

  private String region = "us-east-1";
  private String accessKey = "yippilo";
  private String secretKey = "yippilo-secret";
  private String bucket = "yippilo-media";
  private boolean pathStyleAccess = true;

  public String getEndpoint() {
    return endpoint;
  }

  public void setEndpoint(String endpoint) {
    this.endpoint = endpoint;
  }

  public String getPublicEndpoint() {
    return publicEndpoint;
  }

  public void setPublicEndpoint(String publicEndpoint) {
    this.publicEndpoint = publicEndpoint;
  }

  public String getRegion() {
    return region;
  }

  public void setRegion(String region) {
    this.region = region;
  }

  public String getAccessKey() {
    return accessKey;
  }

  public void setAccessKey(String accessKey) {
    this.accessKey = accessKey;
  }

  public String getSecretKey() {
    return secretKey;
  }

  public void setSecretKey(String secretKey) {
    this.secretKey = secretKey;
  }

  public String getBucket() {
    return bucket;
  }

  public void setBucket(String bucket) {
    this.bucket = bucket;
  }

  public boolean isPathStyleAccess() {
    return pathStyleAccess;
  }

  public void setPathStyleAccess(boolean pathStyleAccess) {
    this.pathStyleAccess = pathStyleAccess;
  }
}
