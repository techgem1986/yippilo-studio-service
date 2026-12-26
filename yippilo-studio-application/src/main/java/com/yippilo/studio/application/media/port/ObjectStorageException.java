package com.yippilo.studio.application.media.port;

/**
 * Raised by an object-storage adapter when the store is unreachable or rejects an operation.
 * Messages must never include credentials.
 */
public class ObjectStorageException extends RuntimeException {

  public ObjectStorageException(String message) {
    super(message);
  }

  public ObjectStorageException(String message, Throwable cause) {
    super(message, cause);
  }
}
