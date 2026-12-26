package com.yippilo.studio.application.video.port;

import com.yippilo.studio.domain.video.MotionEffect;
import com.yippilo.studio.domain.video.RenderQuality;
import com.yippilo.studio.domain.video.TransitionKind;
import com.yippilo.studio.domain.video.VisualType;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;

/**
 * Media rendering port implemented by the FFmpeg adapter (T044). The executor prepares local input
 * files (assets, subtitle/watermark overlays, audio tracks) in a per-render work directory and the
 * renderer composes the MP4 plus a thumbnail and validates the output streams.
 */
public interface MediaRenderer {

  /** One scene input: the visual source, timing, effects and optional burned-in subtitle image. */
  record SceneInput(
      Path file,
      VisualType visualType,
      BigDecimal durationSeconds,
      MotionEffect motionEffect,
      TransitionKind transition,
      Path subtitleImage) {}

  /** Everything the renderer needs; all paths are server-generated inside the render work dir. */
  record RenderRequest(
      Path workDir,
      int width,
      int height,
      int fps,
      RenderQuality quality,
      List<SceneInput> scenes,
      Path musicFile,
      Path narrationFile,
      Path watermarkImage,
      Path outputFile,
      Path thumbnailFile) {}

  /** Validated render output metadata. */
  record RenderResult(
      Path outputFile,
      Path thumbnailFile,
      BigDecimal durationSeconds,
      int width,
      int height,
      boolean hasAudio) {}

  RenderResult render(RenderRequest request);
}
