package com.yippilo.studio.adapters.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class S3ObjectStorageAdapterTest {

  private static S3StorageSettings settings(String endpoint, String publicEndpoint) {
    return new S3StorageSettings(
        endpoint,
        publicEndpoint,
        "us-east-1",
        "yippilo",
        "super-secret-value",
        "yippilo-media",
        true);
  }

  @Test
  void presignedUrlUsesThePublicEndpointWithSignatureAndExpiry() {
    S3ObjectStorageAdapter adapter =
        new S3ObjectStorageAdapter(settings("http://seaweedfs:8333", "http://localhost:8333"));

    URI url = adapter.presignedGetUrl("users/ws/media/asset/v1/file.png", Duration.ofMinutes(2));

    assertThat(url.getHost()).isEqualTo("localhost");
    assertThat(url.getPort()).isEqualTo(8333);
    assertThat(url.getPath()).isEqualTo("/yippilo-media/users/ws/media/asset/v1/file.png");
    assertThat(url.getQuery()).contains("X-Amz-Signature=").contains("X-Amz-Expires=120");
  }

  @Test
  void internalPresignedUrlUsesTheServiceEndpoint() {
    S3ObjectStorageAdapter adapter =
        new S3ObjectStorageAdapter(settings("http://seaweedfs:8333", "http://localhost:8333"));

    URI url =
        adapter.presignedInternalGetUrl("users/ws/media/asset/v1/file.png", Duration.ofMinutes(2));

    assertThat(url.getHost()).isEqualTo("seaweedfs");
    assertThat(url.getPort()).isEqualTo(8333);
    assertThat(url.getQuery()).contains("X-Amz-Signature=").contains("X-Amz-Expires=120");
  }

  @Test
  void publicEndpointFallsBackToEndpointAndSecretIsMasked() {
    S3StorageSettings fallback = settings("http://localhost:8333", "");
    assertThat(fallback.publicEndpoint()).isEqualTo("http://localhost:8333");
    S3StorageSettings configured = settings("http://seaweedfs:8333", "http://localhost:8333");
    assertThat(configured.toString())
        .doesNotContain("super-secret-value")
        .contains("secretKey=***");
  }

  @Test
  void rejectsInvalidSettingsAndObjectKeys() {
    assertThatThrownBy(() -> settings("ftp://storage", ""))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("http");
    assertThatThrownBy(() ->
            new S3StorageSettings(
                "http://localhost:8333", "", "us-east-1", "k", "s", "Bad_Bucket", true))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("bucket");

    S3ObjectStorageAdapter adapter =
        new S3ObjectStorageAdapter(settings("http://localhost:8333", ""));
    assertThatThrownBy(() -> adapter.delete("../escape"))
        .isInstanceOf(com.yippilo.studio.application.media.port.ObjectStorageException.class);
    assertThatThrownBy(() -> adapter.delete("/absolute"))
        .isInstanceOf(com.yippilo.studio.application.media.port.ObjectStorageException.class);
  }
}
