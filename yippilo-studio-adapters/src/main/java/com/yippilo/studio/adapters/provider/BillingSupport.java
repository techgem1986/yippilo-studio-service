package com.yippilo.studio.adapters.provider;

import static com.yippilo.studio.adapters.provider.ProviderAdapterSupport.requireSuccess;

import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/** Shared parsing and error handling for provider billing adapters. */
final class BillingSupport {

  static final int TIMEOUT_SECONDS = 15;

  private BillingSupport() {}

  /** Parses a 2xx JSON body; 401/403 becomes an authentication failure carrying the hint. */
  static JsonNode json(ProviderHttpTransport.Response response, String permissionHint) {
    if (response.status() == 401 || response.status() == 403) {
      throw new ProviderCallException(
          ProviderFailureType.AUTHENTICATION,
          permissionHint + " (HTTP " + response.status() + ")");
    }
    requireSuccess(response, "billing lookup");
    return ProviderJson.parse(response.text());
  }

  static String count(long value) {
    return String.format(Locale.US, "%,d", value);
  }
}
