package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.shared.ApplicationException;

/** Maps provider adapter failures to explicit, secret-free application errors. */
final class ProviderErrors {

  private ProviderErrors() {}

  static ApplicationException toApplicationException(ProviderCallException exception) {
    String detail =
        exception.getMessage() == null ? "Provider call failed." : exception.getMessage();
    return switch (exception.failureType()) {
      case AUTHENTICATION ->
          ApplicationException.conflict(
              "PROVIDER_AUTH_FAILED",
              "The provider rejected the credential. Validate or replace it. " + detail);
      case RATE_LIMITED ->
          ApplicationException.rateLimited(
              "PROVIDER_RATE_LIMITED", "The provider rate-limited the request. " + detail);
      case TIMEOUT ->
          ApplicationException.providerUnavailable(
              "PROVIDER_TIMEOUT", "The provider call timed out. " + detail);
      case UNAVAILABLE ->
          ApplicationException.providerUnavailable(
              "PROVIDER_UNAVAILABLE", "The provider is unavailable. " + detail);
      case INVALID_REQUEST ->
          ApplicationException.validation(
              "PROVIDER_INVALID_REQUEST", "The provider rejected the request. " + detail);
      case CONFIGURATION ->
          ApplicationException.providerUnavailable(
              "PROVIDER_CONFIGURATION_ERROR", "Provider configuration error. " + detail);
      case CAPABILITY_NOT_SUPPORTED ->
          ApplicationException.validation(
              "CAPABILITY_NOT_SUPPORTED",
              "The provider does not support this capability. " + detail);
      case UNKNOWN ->
          ApplicationException.providerUnavailable(
              "PROVIDER_ERROR", "Provider call failed. " + detail);
    };
  }

  static boolean isFallbackEligible(ApplicationException exception) {
    return switch (exception.category()) {
      case PROVIDER_UNAVAILABLE, RATE_LIMITED -> true;
      default ->
          "MODEL_DISABLED".equals(exception.code())
              || "PROVIDER_DISABLED".equals(exception.code())
              || "CAPABILITY_NOT_SUPPORTED".equals(exception.code());
    };
  }

  static ProviderFailureType failureTypeOf(ProviderCallException exception) {
    return exception.failureType();
  }
}
