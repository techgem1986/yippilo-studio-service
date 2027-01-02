package com.yippilo.studio.application.provider.billing;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import java.time.LocalDate;

/** Reads billing and usage reports from one AI provider. */
public interface ProviderBillingAdapter {

  String providerCode();

  /** The provider's own billing page. */
  String consoleUrl();

  /**
   * False for providers whose billing cannot be read with an API key; they use the Google Cloud
   * billing settings instead.
   */
  default boolean usesApiKey() {
    return true;
  }

  ProviderBillingReport fetch(Request request);

  /**
   * @param apiCredential the provider's configured API key; null when {@link #usesApiKey()} is false
   * @param cloudBilling the Google Cloud billing access; null when not configured or not needed
   * @param from first day (UTC, inclusive)
   * @param to last day (UTC, inclusive)
   */
  record Request(
      CredentialContext apiCredential,
      GoogleCloudBillingCredentials cloudBilling,
      LocalDate from,
      LocalDate to) {}
}
