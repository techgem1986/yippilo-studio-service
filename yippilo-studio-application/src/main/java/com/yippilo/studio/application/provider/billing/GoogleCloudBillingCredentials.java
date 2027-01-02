package com.yippilo.studio.application.provider.billing;

/** Decrypted service account key and the BigQuery billing export table it reads. */
public record GoogleCloudBillingCredentials(String serviceAccountJson, String exportTable) {

  @Override
  public String toString() {
    return "GoogleCloudBillingCredentials[serviceAccountJson=***, exportTable=" + exportTable + "]";
  }
}
