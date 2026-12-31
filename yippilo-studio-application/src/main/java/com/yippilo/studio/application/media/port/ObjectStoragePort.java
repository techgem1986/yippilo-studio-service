package com.yippilo.studio.application.media.port;

import java.io.InputStream;
import java.net.URI;
import java.time.Duration;

/**
 * S3-compatible object storage port (FR-MEDIA-004/011, SRS §5.3). The application depends only on
 * this port so SeaweedFS/S3 remains an adapter concern; media binaries never enter PostgreSQL.
 */
public interface ObjectStoragePort {

  /** Result of storing an object: its key, stored size, SHA-256 checksum and content type. */
  record StoredObject(
      String objectKey, long sizeBytes, String checksumSha256, String contentType) {}

  /**
   * Streams {@code content} (exactly {@code contentLength} bytes) to the object store and returns
   * the stored metadata including the SHA-256 checksum computed while streaming.
   */
  StoredObject put(String objectKey, InputStream content, long contentLength, String contentType);

  /**
   * Reads an object's bytes in full (used for bounded internal transforms such as transcription).
   */
  byte[] get(String objectKey);

  /** Opens a streaming read of the object; the caller closes the stream. */
  InputStream openStream(String objectKey);

  /** Creates a short-lived presigned GET URL for the object. */
  URI presignedGetUrl(String objectKey, Duration ttl);

  /**
   * Creates a short-lived presigned GET URL signed against the endpoint this service itself talks
   * to (the internal container/storage address rather than the browser-facing one). Used when the
   * service downloads the object itself — a social upload that pushes the bytes to the provider —
   * so no publicly reachable URL is required.
   */
  URI presignedInternalGetUrl(String objectKey, Duration ttl);

  /** Deletes the object; deleting a missing object is not an error. */
  void delete(String objectKey);

  /**
   * Deletes every object whose key starts with the prefix (user/media cleanup). Deleting a prefix
   * with no objects is not an error. Returns the number of objects removed.
   */
  int deletePrefix(String prefix);

  boolean exists(String objectKey);

  /** Size in bytes of a stored object; throws {@link ObjectStorageException} when it is missing. */
  long size(String objectKey);
}
