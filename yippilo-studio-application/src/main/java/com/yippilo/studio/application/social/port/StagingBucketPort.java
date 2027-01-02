package com.yippilo.studio.application.social.port;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;

/** Firebase Storage bucket used to stage videos for platforms that download them. */
public interface StagingBucketPort {

  /** Decrypted access to the configured bucket. */
  record Access(String serviceAccountJson, String bucket) {
    @Override
    public String toString() {
      return "Access[serviceAccountJson=***, bucket=" + bucket + "]";
    }
  }

  void upload(Access access, String name, InputStream content, String contentType)
      throws IOException;

  /** A time-limited download URL; the bucket itself stays private. */
  URI signedUrl(Access access, String name, Duration ttl);

  /** Deletes the object; deleting a missing object is not an error. */
  void delete(Access access, String name);

  /** Deletes objects under {@code prefix} created before {@code cutoff}; returns the count. */
  int deleteOlderThan(Access access, String prefix, Instant cutoff);
}
