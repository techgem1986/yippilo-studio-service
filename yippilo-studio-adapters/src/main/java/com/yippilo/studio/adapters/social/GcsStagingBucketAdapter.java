package com.yippilo.studio.adapters.social;

import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import com.yippilo.studio.application.social.port.StagingBucketPort;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** Firebase Storage is a Google Cloud Storage bucket, so it is accessed through the GCS client. */
@Component
public class GcsStagingBucketAdapter implements StagingBucketPort {

  @Override
  public void upload(Access access, String name, InputStream content, String contentType)
      throws IOException {
    try (Storage storage = client(access)) {
      storage.createFrom(
          BlobInfo.newBuilder(access.bucket(), name).setContentType(contentType).build(), content);
    } catch (IOException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new IOException("Firebase Storage upload failed.", exception);
    }
  }

  @Override
  public URI signedUrl(Access access, String name, Duration ttl) {
    return with(
        access,
        storage ->
            URI.create(
                storage
                    .signUrl(
                        BlobInfo.newBuilder(access.bucket(), name).build(),
                        ttl.toSeconds(),
                        TimeUnit.SECONDS,
                        Storage.SignUrlOption.withV4Signature())
                    .toString()));
  }

  @Override
  public void delete(Access access, String name) {
    with(access, storage -> storage.delete(BlobId.of(access.bucket(), name)));
  }

  @Override
  public int deleteOlderThan(Access access, String prefix, Instant cutoff) {
    return with(
        access,
        storage -> {
          int removed = 0;
          for (Blob blob :
              storage.list(access.bucket(), Storage.BlobListOption.prefix(prefix)).iterateAll()) {
            if (blob.getCreateTimeOffsetDateTime().toInstant().isBefore(cutoff)
                && storage.delete(blob.getBlobId())) {
              removed++;
            }
          }
          return removed;
        });
  }

  private interface Operation<T> {
    T apply(Storage storage);
  }

  private static <T> T with(Access access, Operation<T> operation) {
    try (Storage storage = client(access)) {
      return operation.apply(storage);
    } catch (RuntimeException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new IllegalStateException("Firebase Storage request failed.", exception);
    }
  }

  private static Storage client(Access access) {
    try {
      ServiceAccountCredentials credentials =
          ServiceAccountCredentials.fromStream(
              new ByteArrayInputStream(
                  access.serviceAccountJson().getBytes(StandardCharsets.UTF_8)));
      return StorageOptions.newBuilder()
          .setCredentials(credentials)
          .setProjectId(credentials.getProjectId())
          .build()
          .getService();
    } catch (IOException exception) {
      throw new UncheckedIOException("The service account key could not be read.", exception);
    }
  }
}
