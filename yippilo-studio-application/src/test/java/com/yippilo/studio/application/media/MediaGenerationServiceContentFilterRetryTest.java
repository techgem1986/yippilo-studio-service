package com.yippilo.studio.application.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.provider.ProviderInvocationService.GenerateImageCommand;
import com.yippilo.studio.application.provider.ProviderInvocationService.MediaInvocationOutcome;
import com.yippilo.studio.application.provider.ai.ImageGenerationProvider;
import com.yippilo.studio.application.shared.ApplicationException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class MediaGenerationServiceContentFilterRetryTest {

  private static final UUID USER = UUID.randomUUID();
  private static final UUID SERIES = UUID.randomUUID();

  private final ProviderInvocationService invocationService = mock(ProviderInvocationService.class);

  /** The collaborators the retry never touches are left null: it only calls the provider. */
  private final MediaGenerationService service =
      new MediaGenerationService(
          null, null, invocationService, null, null, null, null, null, null, null, null, null);

  @Test
  void retriesOnceWithASoftenedPromptWhenTheSafetyFilterRejectsTheShot() {
    MediaInvocationOutcome<ImageGenerationProvider.ImageGenerationResult> outcome = imageOutcome();
    when(invocationService.generateImage(any()))
        .thenThrow(
            ApplicationException.validation(
                "PROVIDER_CONTENT_FILTERED",
                "Cloudflare's prompt filter rejected the image generation prompt (error code"
                    + " 8007). Input prompt contains NSFW content."))
        .thenReturn(outcome);

    MediaGenerationService.ImageAttempt attempt =
        service.generateImageSafely(
            USER,
            USER,
            "A bloodied knight holding a sword — anime still",
            768,
            1344,
            "media-job-1-a0",
            "media-job-1-a0-safe",
            SERIES,
            "req-1");

    assertThat(attempt.softened()).isTrue();
    assertThat(attempt.outcome()).isSameAs(outcome);
    assertThat(attempt.prompt()).isEqualTo("A weathered knight holding a prop — anime still");
    ArgumentCaptor<GenerateImageCommand> calls =
        ArgumentCaptor.forClass(GenerateImageCommand.class);
    verify(invocationService, times(2)).generateImage(calls.capture());
    List<GenerateImageCommand> commands = calls.getAllValues();
    assertThat(commands.get(0).prompt())
        .isEqualTo("A bloodied knight holding a sword — anime still");
    assertThat(commands.get(0).idempotencyKey()).isEqualTo("media-job-1-a0");
    // The retry cannot reuse the rejected attempt's key: its released reservation counts as spent.
    assertThat(commands.get(1).idempotencyKey()).isEqualTo("media-job-1-a0-safe");
  }

  @Test
  void refusesToRetryWhenThereIsNothingToSoften() {
    when(invocationService.generateImage(any()))
        .thenThrow(ApplicationException.validation("PROVIDER_CONTENT_FILTERED", "rejected"));

    assertThatThrownBy(() ->
            service.generateImageSafely(
                USER,
                USER,
                "A wide shot of a warm living room — cinematic still",
                768,
                1344,
                "media-job-1-a0",
                "media-job-1-a0-safe",
                SERIES,
                "req-1"))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("PROVIDER_CONTENT_FILTERED"));
    verify(invocationService, times(1)).generateImage(any());
  }

  @Test
  void otherFailuresAreSurfacedWithoutARetry() {
    when(invocationService.generateImage(any()))
        .thenThrow(ApplicationException.validation("PROVIDER_INVALID_REQUEST", "bad size"));

    assertThatThrownBy(() ->
            service.generateImageSafely(
                USER,
                USER,
                "A bloodied knight — anime still",
                768,
                1344,
                "media-job-1-a0",
                "media-job-1-a0-safe",
                SERIES,
                "req-1"))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("PROVIDER_INVALID_REQUEST"));
    verify(invocationService, times(1)).generateImage(any());
  }

  private static MediaInvocationOutcome<ImageGenerationProvider.ImageGenerationResult>
      imageOutcome() {
    return new MediaInvocationOutcome<>(
        new ImageGenerationProvider.ImageGenerationResult(
            new byte[] {1, 2, 3}, "image/png", 768, 1344, null, null, 120L),
        UUID.randomUUID(),
        UUID.randomUUID(),
        false,
        com.yippilo.studio.domain.provider.CostType.ESTIMATED,
        java.math.BigDecimal.ZERO,
        "USD",
        UUID.randomUUID());
  }
}
