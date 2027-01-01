package com.yippilo.studio.application.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.shared.ApplicationException;
import org.junit.jupiter.api.Test;

class ProviderErrorsTest {

  @Test
  void contentFilterRejectionsBecomeAnExplicitActionableError() {
    ApplicationException error =
        ProviderErrors.toApplicationException(
            new ProviderCallException(
                ProviderFailureType.CONTENT_FILTERED,
                false,
                "Cloudflare's prompt filter rejected the image generation prompt (error code 8007)."
                    + " Input prompt contains NSFW content."));

    assertThat(error.code()).isEqualTo("PROVIDER_CONTENT_FILTERED");
    assertThat(error.getMessage())
        .contains("safety filter")
        .contains("Reword the prompt")
        .contains("error code 8007");
    // A second provider would reject the same wording, so a fallback call cannot help.
    assertThat(ProviderErrors.isFallbackEligible(error)).isFalse();
  }

  @Test
  void contentFilterRejectionsAreNeverRetried() {
    assertThat(ProviderFailureType.CONTENT_FILTERED.retryable()).isFalse();
  }

  @Test
  void uncertainProviderFailuresAreNeitherRetriedNorSentToAnotherProvider() {
    for (ProviderFailureType type : new ProviderFailureType[] {
        ProviderFailureType.TIMEOUT, ProviderFailureType.UNAVAILABLE}) {
      ProviderCallException exception = new ProviderCallException(type, "failure");
      assertThat(ProviderErrors.safeToRetry(exception)).isFalse();
      assertThat(ProviderErrors.isFallbackEligible(ProviderErrors.toApplicationException(exception)))
          .isFalse();
    }
    ProviderCallException rateLimit =
        new ProviderCallException(ProviderFailureType.RATE_LIMITED, "rate limited");
    assertThat(ProviderErrors.safeToRetry(rateLimit)).isTrue();
    assertThat(ProviderErrors.isFallbackEligible(ProviderErrors.toApplicationException(rateLimit)))
        .isTrue();
  }
}
