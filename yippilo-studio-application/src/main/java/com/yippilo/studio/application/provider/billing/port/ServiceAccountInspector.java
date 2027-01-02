package com.yippilo.studio.application.provider.billing.port;

/** Validates a Google service account key file. */
public interface ServiceAccountInspector {

  record Identity(String clientEmail, String projectId) {}

  /**
   * @throws IllegalArgumentException when the JSON is not a usable service account key; the message
   *     never contains key material
   */
  Identity inspect(String serviceAccountJson);
}
