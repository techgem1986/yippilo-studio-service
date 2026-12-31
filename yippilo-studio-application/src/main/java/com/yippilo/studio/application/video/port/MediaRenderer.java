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
      List<SubtitleCue> subtitleCues,
      boolean coverCrop) {

    public SceneInput {
      subtitleCues = subtitleCues == null ? List.of() : List.copyOf(subtitleCues);
    }

    /** Scene without cover-crop information (blurred backdrop fit for stills). */
    public SceneInput(
        Path file,
        VisualType visualType,
        BigDecimal durationSeconds,
        MotionEffect motionEffect,
        TransitionKind transition,
        List<SubtitleCue> subtitleCues) {
      this(file, visualType, durationSeconds, motionEffect, transition, subtitleCues, false);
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
      Path thumbnailFile,
      Path subtitleFile,
      Path fontsDir,
      /**
       * Seconds of video before the narration starts (the branded welcome frame). The narration is
       * delayed by this much in the audio mix so it still lines up with the first scene.
       */
      BigDecimal narrationDelaySeconds) {

    public RenderRequest {
      narrationDelaySeconds =
          narrationDelaySeconds == null || narrationDelaySeconds.signum() < 0
              ? BigDecimal.ZERO
              : narrationDelaySeconds;
    }

    /** Render request without a welcome-frame offset (the narration starts with the video). */
    public RenderRequest(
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
        Path thumbnailFile,
        Path subtitleFile,
        Path fontsDir) {
      this(
          workDir,
          width,
          height,
          fps,
          quality,
          scenes,
          musicFile,
          narrationFile,
          watermarkImage,
          outputFile,
          thumbnailFile,
          subtitleFile,
          fontsDir,
          BigDecimal.ZERO);
    }

    /** Render request without an ASS subtitle file (uses per-scene caption PNG overlays). */
    public RenderRequest(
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
        Path thumbnailFile) {
      this(
          workDir,
          width,
          height,
          fps,
          quality,
          scenes,
          musicFile,
          narrationFile,
          watermarkImage,
          outputFile,
          thumbnailFile,
          null,
          null,
          BigDecimal.ZERO);
    }
  }

  /** Validated render output metadata. */
  record RenderResult(
      Path outputFile,
      Path thumbnailFile,
      BigDecimal durationSeconds,
      int width,
      int height,
      boolean hasAudio,
      BigDecimal integratedLoudness) {

    /** Result without a measured integrated loudness (audio missing or unmeasurable). */
    public RenderResult(
        Path outputFile,
        Path thumbnailFile,
        BigDecimal durationSeconds,
        int width,
        int height,
        boolean hasAudio) {
      this(outputFile, thumbnailFile, durationSeconds, width, height, hasAudio, null);
    }
  }

  RenderResult render(RenderRequest request);

  /** Duration of an audio file in seconds, used to align the scene timeline to the voiceover. */
  BigDecimal audioDurationSeconds(Path audioFile);

  /** Long silences in an audio file, used to snap scene cuts to speech pauses. */
  List<SpeechPause> speechPauses(Path audioFile);
}
