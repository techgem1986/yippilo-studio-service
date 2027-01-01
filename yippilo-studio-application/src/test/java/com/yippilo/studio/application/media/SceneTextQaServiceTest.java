package com.yippilo.studio.application.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.provider.ProviderInvocationService.AnalyseImageCommand;
import com.yippilo.studio.application.provider.ProviderInvocationService.MediaInvocationOutcome;
import com.yippilo.studio.application.provider.ai.ImageAnalysisProvider;
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.provider.CostType;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The lettering check (P2.3, REQ-VQ-03) reports what the routed vision model found, and never turns
 * a check that could not run into a clean picture.
 */
class SceneTextQaServiceTest {

  private static final UUID USER = UUID.randomUUID();
  private static final UUID SERIES = UUID.randomUUID();

  private static MediaInvocationOutcome<ImageAnalysisProvider.ImageAnalysisResult> outcome(
      ImageAnalysisProvider.ImageAnalysisResult result) {
    return new MediaInvocationOutcome<>(
        result,
        UUID.randomUUID(),
        UUID.randomUUID(),
        false,
        CostType.ESTIMATED,
        new BigDecimal("0.0015"),
        "USD",
        UUID.randomUUID());
  }

  @Test
  void reportsTheTextTheVisionModelFoundWithItsConfidence() {
    ProviderInvocationService invocation = mock(ProviderInvocationService.class);
    when(invocation.analyseImage(any()))
        .thenReturn(
            outcome(
                new ImageAnalysisProvider.ImageAnalysisResult(
                    List.of(new ImageAnalysisProvider.DetectedText("FOLLOW FOR MORE", 0.92)),
                    TokenUsage.none(),
                    null,
                    "req-1",
                    120L)));
    SceneTextQaService service = new SceneTextQaService(invocation);

    SceneTextQaService.Result result =
        service.check(
            USER, SERIES, new byte[] {1, 2, 3}, "image/png", "visual-check:asset-1", "req-1");

    assertThat(result.outcome()).isEqualTo(SceneTextQaService.Outcome.TEXT_FOUND);
    assertThat(result.text()).isEqualTo("FOLLOW FOR MORE");
    assertThat(result.confidence()).isEqualTo(0.92);
    assertThat(result.unavailable()).isFalse();

    ArgumentCaptor<AnalyseImageCommand> command =
        ArgumentCaptor.forClass(AnalyseImageCommand.class);
    verify(invocation).analyseImage(command.capture());
    assertThat(command.getValue().userId()).isEqualTo(USER);
    assertThat(command.getValue().seriesId()).isEqualTo(SERIES);
    assertThat(command.getValue().idempotencyKey()).isEqualTo("visual-check:asset-1");
    assertThat(command.getValue().mimeType()).isEqualTo("image/png");
  }

  @Test
  void aPictureWithoutTextIsClean() {
    ProviderInvocationService invocation = mock(ProviderInvocationService.class);
    when(invocation.analyseImage(any()))
        .thenReturn(
            outcome(
                new ImageAnalysisProvider.ImageAnalysisResult(
                    List.of(), TokenUsage.none(), null, "req-2", 90L)));

    SceneTextQaService.Result result =
        new SceneTextQaService(invocation)
            .check(USER, SERIES, new byte[] {9}, "image/png", "k", "req-2");

    assertThat(result.outcome()).isEqualTo(SceneTextQaService.Outcome.CLEAN);
    assertThat(result.textFound()).isFalse();
  }

  @Test
  void aRefusedOrUnroutedCheckIsUnavailableAndNeverClean() {
    ProviderInvocationService unrouted = mock(ProviderInvocationService.class);
    when(unrouted.analyseImage(any()))
        .thenThrow(
            ApplicationException.conflict(
                "TASK_NOT_ROUTED", "No model is mapped for VISUAL_CHECK."));

    SceneTextQaService.Result refused =
        new SceneTextQaService(unrouted).check(USER, SERIES, new byte[] {1}, "image/png", "k", "r");
    assertThat(refused.outcome()).isEqualTo(SceneTextQaService.Outcome.UNAVAILABLE);
    assertThat(refused.detail()).contains("TASK_NOT_ROUTED");

    ProviderInvocationService crashed = mock(ProviderInvocationService.class);
    when(crashed.analyseImage(any())).thenThrow(new IllegalStateException("provider exploded"));
    assertThat(
            new SceneTextQaService(crashed)
                .check(USER, SERIES, new byte[] {1}, "image/png", "k", "r")
                .outcome())
        .isEqualTo(SceneTextQaService.Outcome.UNAVAILABLE);

    // An unreadable picture is not sent anywhere and is still not reported as clean.
    SceneTextQaService.Result empty =
        new SceneTextQaService(unrouted).check(USER, SERIES, new byte[0], "image/png", "k", "r");
    assertThat(empty.outcome()).isEqualTo(SceneTextQaService.Outcome.UNAVAILABLE);
  }

  @Test
  void theIdempotencyKeyChangesWithTheAssetVersionAndTheCheckVersion() {
    UUID assetId = UUID.randomUUID();

    assertThat(SceneTextQaService.idempotencyKey(assetId, 1, "3"))
        .isEqualTo(SceneTextQaService.idempotencyKey(assetId, 1, "3"))
        .isNotEqualTo(SceneTextQaService.idempotencyKey(assetId, 2, "3"))
        .isNotEqualTo(SceneTextQaService.idempotencyKey(assetId, 1, "4"));
  }
}
