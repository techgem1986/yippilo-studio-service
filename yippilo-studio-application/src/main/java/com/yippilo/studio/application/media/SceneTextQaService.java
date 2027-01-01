package com.yippilo.studio.application.media;

import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.provider.ProviderInvocationService.AnalyseImageCommand;
import com.yippilo.studio.application.provider.ProviderInvocationService.MediaInvocationOutcome;
import com.yippilo.studio.application.provider.ai.ImageAnalysisProvider;
import com.yippilo.studio.application.shared.ApplicationException;

/**
 * Reads the text an image model painted into a generated picture (P2.3, REQ-VQ-03) through the
 * ordinary provider pipeline: the call is routed as {@code VISUAL_CHECK} (so only a model that
 * advertises {@code VISION} can serve it), takes its own budget reservation and usage row, and
 * carries a stable idempotency key so a retry cannot double-charge.
 *
 * <p>The service never decides that a picture is clean when the check could not run: a missing
 * route, missing credential or provider failure comes back as {@link Outcome#UNAVAILABLE}, which
 * the render report records as an unknown finding.
 */
public final class SceneTextQaService {

  public enum Outcome {
    CLEAN,
    TEXT_FOUND,
    UNAVAILABLE
  }

  /** Verdict for one picture: the lettering found, or why the check could not run. */
  public record Result(Outcome outcome, String text, Double confidence, String detail) {

    public Result {
      text = text == null ? "" : text.strip();
      detail = detail == null ? "" : detail.strip();
    }

    public boolean textFound() {
      return outcome == Outcome.TEXT_FOUND && !text.isEmpty();
    }

    public boolean unavailable() {
      return outcome == Outcome.UNAVAILABLE;
    }
  }

  private final ProviderInvocationService invocationService;

  public SceneTextQaService(ProviderInvocationService invocationService) {
    this.invocationService = invocationService;
  }

  /**
   * Stable idempotency key for one picture version and check version: the same asset checked twice
   * is the same paid call, not a second charge.
   */
  public static String idempotencyKey(
      java.util.UUID assetId, int assetVersion, String checkVersion) {
    return "visual-check:" + assetId + ":v" + assetVersion + ":" + checkVersion;
  }

  /**
   * Reads one picture. Never throws: a provider refusal is a check that did not run.
   *
   * @param userId owner whose provider route and budget govern the call
   * @param seriesId series the picture belongs to (budget scope), may be null
   */
  public Result check(
      java.util.UUID userId,
      java.util.UUID seriesId,
      byte[] imageBytes,
      String mimeType,
      String idempotencyKey,
      String requestId) {
    if (imageBytes == null || imageBytes.length == 0) {
      return new Result(Outcome.UNAVAILABLE, "", null, "the picture could not be read");
    }
    try {
      MediaInvocationOutcome<ImageAnalysisProvider.ImageAnalysisResult> outcome =
          invocationService.analyseImage(
              new AnalyseImageCommand(
                  userId, userId, imageBytes, mimeType, null, idempotencyKey, seriesId, requestId));
      ImageAnalysisProvider.ImageAnalysisResult result = outcome == null ? null : outcome.result();
      if (result == null) {
        return new Result(Outcome.UNAVAILABLE, "", null, "the vision provider returned no result");
      }
      if (result.textFree()) {
        return new Result(Outcome.CLEAN, "", null, "");
      }
      ImageAnalysisProvider.DetectedText found = result.detections().get(0);
      return new Result(Outcome.TEXT_FOUND, found.text(), found.confidence(), "");
    } catch (ApplicationException exception) {
      return new Result(
          Outcome.UNAVAILABLE, "", null, exception.code() + ": " + exception.getMessage());
    } catch (RuntimeException exception) {
      String message = exception.getMessage();
      return new Result(
          Outcome.UNAVAILABLE, "", null, message == null ? "the check failed" : message);
    }
  }
}
