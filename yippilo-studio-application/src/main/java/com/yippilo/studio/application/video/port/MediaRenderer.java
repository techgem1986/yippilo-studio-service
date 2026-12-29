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

  /**
   * One burned-in caption: a full-frame overlay PNG plus the window inside its scene, in seconds.
   * Cues are timed so captions change with the narration instead of freezing for the scene.
   */
  record SubtitleCue(Path image, BigDecimal startSeconds, BigDecimal endSeconds) {}

  /** A stretch of silence measured in the narration track (seconds from the start of the track). */
  record SpeechPause(BigDecimal startSeconds, BigDecimal endSeconds) {}

  /** One scene input: the visual source, timing, effects and optional burned-in caption cues. */
  record SceneInput(
      Path file,
      VisualType visualType,
      BigDecimal durationSeconds,
      MotionEffect motionEffect,
      TransitionKind transition,
      List<SubtitleCue> subtitleCues) {

    public SceneInput {
      subtitleCues = subtitleCues == null ? List.of() : List.copyOf(subtitleCues);
    }
  }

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

  /** Duration of an audio file in seconds, used to align the scene timeline to the voiceover. */
  BigDecimal audioDurationSeconds(Path audioFile);

  /** Long silences in an audio file, used to snap scene cuts to speech pauses. */
  List<SpeechPause> speechPauses(Path audioFile);
}
