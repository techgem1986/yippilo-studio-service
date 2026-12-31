package com.yippilo.studio.adapters.rendering;

import com.yippilo.studio.application.video.TextOverlayRenderer;
import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.domain.video.MotionEffect;
import com.yippilo.studio.domain.video.RenderQuality;
import com.yippilo.studio.domain.video.TransitionKind;
import com.yippilo.studio.domain.video.VisualType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure FFmpeg argument construction for video composition (FR-VID-002..014). The filter graph
 * contains only server-generated numbers and stream labels — user text is burned in through overlay
 * PNGs and file paths are passed as separate process arguments — so no filter-string or shell
 * injection is possible.
 *
 * <p>Pipeline: normalize each scene (scale/crop to the project dimensions, fps, yuv420p, trim),
 * apply zoom/pan motion for still images, overlay the scene subtitle PNG, join scenes with concat
 * (CUT) or xfade (FADE/WIPE), overlay the brand watermark, mix narration over background music and
 * encode H.264/AAC MP4.
 */
public final class FfmpegCommandBuilder {

  /** Complete FFmpeg invocation plus the timeline duration the output must validate against. */
  public record Plan(List<String> arguments, BigDecimal expectedDurationSeconds) {}

  private static final BigDecimal MAX_TRANSITION_SECONDS = new BigDecimal("0.5");
  private static final BigDecimal MIN_TRANSITION_SECONDS = new BigDecimal("0.05");

  /**
   * Zoom travel of a slow push/zoom across a full scene (18% is clearly visible on a phone). A shot
   * is now held for 2.5–5 seconds, so the same travel reads as steady motion instead of a crawl.
   */
  private static final double ZOOM_RANGE = 0.18;

  private FfmpegCommandBuilder() {}

  public static Plan videoPlan(MediaRenderer.RenderRequest request) {
    return videoPlan(request, null);
  }

  /**
   * Builds the render command. When {@code loudness} carries a measurement of the mix, the audio is
   * normalised with a transparent linear gain; otherwise peaks are only limited, so a render never
   * fails because the optional measurement pass did not run.
   */
  public static Plan videoPlan(MediaRenderer.RenderRequest request, LoudnessMeasurement loudness) {
    List<MediaRenderer.SceneInput> scenes = request.scenes();
    if (scenes == null || scenes.isEmpty()) {
      throw new IllegalArgumentException("At least one scene is required to plan a render.");
    }
    int fps = request.fps();
    List<String> args = new ArrayList<>();
    args.addAll(List.of("-y", "-nostdin", "-hide_banner", "-loglevel", "error"));
    int inputCount = 0;
    int[] videoInput = new int[scenes.size()];
    int[][] subtitleInputs = new int[scenes.size()][];
    for (int i = 0; i < scenes.size(); i++) {
      MediaRenderer.SceneInput scene = scenes.get(i);
      BigDecimal duration = seconds(scene.durationSeconds());
      if (scene.visualType() == VisualType.IMAGE) {
        args.addAll(List.of("-i", scene.file().toString()));
      } else {
        args.addAll(
            List.of("-stream_loop", "-1", "-t", fmt(duration), "-i", scene.file().toString()));
      }
      videoInput[i] = inputCount++;
      if (request.subtitleFile() != null) {
        // Captions come from one ASS file drawn by libass, so no per-cue PNG inputs exist.
        subtitleInputs[i] = new int[0];
        continue;
      }
      List<MediaRenderer.SubtitleCue> cues = scene.subtitleCues();
      int[] cueInputs = new int[cues.size()];
      for (int cue = 0; cue < cues.size(); cue++) {
        // Each caption still is decoded exactly once: the graph duplicates that frame for the cue's
        // duration (tpad clones the frame reference). Looping the PNG input at the video frame rate
        // instead made FFmpeg decode the same image 30 times a second per cue and pushed renders
        // past the worker container's memory limit.
        args.addAll(List.of("-threads", "1", "-i", cues.get(cue).image().toString()));
        cueInputs[cue] = inputCount++;
      }
      subtitleInputs[i] = cueInputs;
    }
    BigDecimal[] durations = new BigDecimal[scenes.size()];
    for (int i = 0; i < scenes.size(); i++) {
      durations[i] = seconds(scenes.get(i).durationSeconds());
    }
    BigDecimal[] transitionDurations = new BigDecimal[Math.max(0, scenes.size() - 1)];
    BigDecimal totalDuration = durations[0];
    for (int i = 1; i < scenes.size(); i++) {
      if (scenes.get(i - 1).transition() == TransitionKind.CUT) {
        transitionDurations[i - 1] = BigDecimal.ZERO;
        totalDuration = totalDuration.add(durations[i]);
      } else {
        BigDecimal td = transitionDuration(durations[i - 1], durations[i]);
        transitionDurations[i - 1] = td;
        totalDuration = totalDuration.add(durations[i]).subtract(td);
      }
    }
    int musicInput = -1;
    if (request.musicFile() != null) {
      args.addAll(
          List.of(
              "-stream_loop",
              "-1",
              "-t",
              fmt(totalDuration),
              "-i",
              request.musicFile().toString()));
      musicInput = inputCount++;
    }
    int narrationInput = -1;
    if (request.narrationFile() != null) {
      args.addAll(List.of("-i", request.narrationFile().toString()));
      narrationInput = inputCount++;
    }
    int watermarkInput = -1;
    if (request.watermarkImage() != null) {
      args.addAll(
          List.of(
              "-loop",
              "1",
              "-framerate",
              String.valueOf(fps),
              "-t",
              fmt(totalDuration),
              "-i",
              request.watermarkImage().toString()));
      watermarkInput = inputCount++;
    }
    String width = String.valueOf(request.width());
    String height = String.valueOf(request.height());
    String captionBandTop = String.valueOf(TextOverlayRenderer.captionBandTop(request.height()));
    List<String> filters = new ArrayList<>();
    for (int i = 0; i < scenes.size(); i++) {
      MediaRenderer.SceneInput scene = scenes.get(i);
      String dur = fmt(durations[i]);
      String sceneLabel = "s" + i;
      StringBuilder chain;
      if (scene.visualType() == VisualType.IMAGE) {
        String head;
        List<String> steps = new ArrayList<>();
        if (scene.coverCrop()) {
          // A still whose orientation already matches the frame (a portrait image on a 9:16 video)
          // fills the frame edge to edge: a blurred backdrop copy would leave visible bands.
          head = "[" + videoInput[i] + ":v]";
          steps.add(coverCrop(width, height));
        } else {
          // Generated stills that do not match the project frame (a square image on a vertical
          // video) are fitted inside the frame over a blurred copy of themselves instead of being
          // cropped: nobody's face, prop or on-screen text gets sliced off.
          String backdrop = "bg" + i;
          String foreground = "fg" + i;
          String composed = "comp" + i;
          filters.add(
              "[" + videoInput[i] + ":v]split=2[" + backdrop + "src][" + foreground + "src]");
          filters.add(
              "[" + backdrop + "src]" + blurredBackdrop(width, height) + "[" + backdrop + "]");
          filters.add(
              "[" + foreground + "src]" + fitInside(width, height) + "[" + foreground + "]");
          filters.add(
              "["
                  + backdrop
                  + "]["
                  + foreground
                  + "]overlay=(W-w)/2:(H-h)/2:format=auto:shortest=1["
                  + composed
                  + "]");
          head = "[" + composed + "]";
        }
        // Steps are joined with commas: a label directly followed by a comma ("[comp0],scale=…")
        // makes FFmpeg parse an empty filter name and abort with "No such filter: ''".
        String upscale = upscaleBeforeMotion(scene.motionEffect(), width, height);
        if (!upscale.isEmpty()) {
          steps.add(upscale);
        }
        if (scene.motionEffect() != MotionEffect.NONE) {
          long frames =
              Math.max(
                  1L,
                  durations[i]
                      .multiply(BigDecimal.valueOf(fps))
                      .setScale(0, RoundingMode.HALF_UP)
                      .longValue());
          steps.add(
              "zoompan="
                  + zoomExpression(scene.motionEffect(), frames, width, height, fps)
                  + ",fps="
                  + fps
                  + ",settb=AVTB,trim=duration="
                  + dur
                  + ",setpts=PTS-STARTPTS,format=yuv420p,setsar=1");
        } else {
          steps.add(
              "fps="
                  + fps
                  + ",format=yuv420p,settb=AVTB,tpad=stop_mode=clone:stop_duration="
                  + dur
                  + ",trim=duration="
                  + dur
                  + ",setpts=PTS-STARTPTS,setsar=1");
        }
        chain = new StringBuilder(head).append(String.join(",", steps));
      } else {
        chain =
            new StringBuilder("[" + videoInput[i] + ":v]")
                .append(coverCrop(width, height))
                .append(",fps=")
                .append(fps)
                .append(",format=yuv420p,settb=AVTB,tpad=stop_mode=clone:stop_duration=")
                .append(dur)
                .append(",trim=duration=")
                .append(dur)
                .append(",setpts=PTS-STARTPTS,setsar=1");
      }
      if (subtitleInputs[i].length > 0) {
        String baseLabel = "vbase" + i;
        filters.add(chain + "[" + baseLabel + "]");
        // The scene's cues are concatenated into one caption stream in cue order: FFmpeg then
        // decodes only the active cue instead of running every cue as a live overlay for the whole
        // scene, which is what exhausted the worker container's memory on multi-cue scenes.
        StringBuilder segments = new StringBuilder();
        List<MediaRenderer.SubtitleCue> cues = scene.subtitleCues();
        for (int cue = 0; cue < subtitleInputs[i].length; cue++) {
          String segmentLabel = "cap" + i + "_" + cue;
          String cueLength = fmt(cueDuration(cues.get(cue), durations[i]));
          filters.add(
              "["
                  + subtitleInputs[i][cue]
                  + ":v]format=rgba,tpad=stop_mode=clone:stop_duration="
                  + cueLength
                  + ",fps="
                  + fps
                  + ",trim=duration="
                  + cueLength
                  + ",setpts=PTS-STARTPTS["
                  + segmentLabel
                  + "]");
          segments.append('[').append(segmentLabel).append(']');
        }
        String captionLabel = "caps" + i;
        if (subtitleInputs[i].length == 1) {
          filters.add(segments + "null[" + captionLabel + "]");
        } else {
          filters.add(
              segments + "concat=n=" + subtitleInputs[i].length + ":v=1:a=0[" + captionLabel + "]");
        }
        filters.add(
            "["
                + baseLabel
                + "]["
                + captionLabel
                + "]overlay=0:"
                + captionBandTop
                + ":format=auto:shortest=0["
                + sceneLabel
                + "]");
      } else {
        filters.add(chain + "[" + sceneLabel + "]");
      }
    }
    String previousLabel = "s0";
    for (int i = 1; i < scenes.size(); i++) {
      TransitionKind transition = scenes.get(i - 1).transition();
      String outLabel = "v" + i;
      if (transition == TransitionKind.CUT) {
        filters.add("[" + previousLabel + "][s" + i + "]concat=n=2:v=1:a=0[" + outLabel + "]");
      } else {
        BigDecimal td = transitionDurations[i - 1];
        BigDecimal offset =
            totalDurationBefore(scenes, durations, transitionDurations, i)
                .subtract(td)
                .max(BigDecimal.ZERO);
        String xfade = transition == TransitionKind.FADE ? "fade" : "wipeleft";
        filters.add(
            "["
                + previousLabel
                + "][s"
                + i
                + "]xfade=transition="
                + xfade
                + ":duration="
                + fmt(td)
                + ":offset="
                + fmt(offset)
                + "["
                + outLabel
                + "]");
      }
      previousLabel = outLabel;
    }
    String finalVideoLabel = previousLabel;
    if (request.subtitleFile() != null) {
      // One ASS file drawn by libass replaces hundreds of PNG overlays: it carries every cue with
      // the active word highlighted, styled from the chosen caption style.
      filters.add("[" + previousLabel + "]" + assFilter(request) + "[vsubs]");
      previousLabel = "vsubs";
      finalVideoLabel = "vsubs";
    }
    if (watermarkInput >= 0) {
      filters.add("[" + watermarkInput + ":v]format=rgba[wm]");
      filters.add("[" + previousLabel + "][wm]overlay=0:0:format=auto:shortest=0[vfinal]");
      finalVideoLabel = "vfinal";
    }
    String audioLabel = null;
    if (narrationInput >= 0 || musicInput >= 0) {
      filters.addAll(
          audioFilters(
              narrationInput,
              musicInput,
              totalDuration,
              loudness,
              false,
              request.narrationDelaySeconds()));
      audioLabel = "aout";
    }
    args.addAll(List.of("-filter_complex", String.join(";", filters)));
    args.addAll(List.of("-map", "[" + finalVideoLabel + "]"));
    if (audioLabel != null) {
      args.addAll(List.of("-map", "[" + audioLabel + "]"));
    } else {
      args.add("-an");
    }
    RenderQuality quality = request.quality() == null ? RenderQuality.STANDARD : request.quality();
    String preset;
    String crf;
    switch (quality) {
      case DRAFT -> {
        preset = "ultrafast";
        crf = "30";
      }
      case HIGH -> {
        preset = "medium";
        crf = "20";
      }
      default -> {
        preset = "veryfast";
        crf = "23";
      }
    }
    args.addAll(List.of("-c:v", "libx264", "-preset", preset, "-crf", crf));
    // Bounded encoder threads: x264's default thread pool kept several full frames per thread and
    // was the single largest contributor to the render's peak memory.
    args.addAll(List.of("-threads", "1"));
    args.addAll(
        List.of(
            "-pix_fmt",
            "yuv420p",
            "-color_range",
            "tv",
            "-colorspace",
            "bt709",
            "-color_primaries",
            "bt709",
            "-color_trc",
            "bt709",
            "-movflags",
            "+faststart",
            "-r",
            String.valueOf(fps)));
    if (audioLabel != null) {
      args.addAll(List.of("-c:a", "aac", "-b:a", "128k", "-ar", "44100", "-ac", "2"));
    }
    args.addAll(List.of("-t", fmt(totalDuration)));
    args.add(request.outputFile().toString());
    return new Plan(List.copyOf(args), totalDuration);
  }

  /**
   * Audio-only pass that measures the loudness of the final mix so the render can normalise with a
   * transparent linear gain (two-pass loudness normalisation). Returns {@code null} when the
   * request carries no audio tracks.
   */
  public static Plan audioLoudnessPlan(MediaRenderer.RenderRequest request) {
    List<MediaRenderer.SceneInput> scenes = request.scenes();
    if (scenes == null || scenes.isEmpty()) {
      return null;
    }
    if (request.musicFile() == null && request.narrationFile() == null) {
      return null;
    }
    BigDecimal totalDuration = timelineDuration(scenes);
    List<String> args = new ArrayList<>();
    args.addAll(List.of("-y", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "info"));
    int inputCount = 0;
    int musicInput = -1;
    if (request.musicFile() != null) {
      args.addAll(
          List.of(
              "-stream_loop",
              "-1",
              "-t",
              fmt(totalDuration),
              "-i",
              request.musicFile().toString()));
      musicInput = inputCount++;
    }
    int narrationInput = -1;
    if (request.narrationFile() != null) {
      args.addAll(List.of("-i", request.narrationFile().toString()));
      narrationInput = inputCount++;
    }
    List<String> filters =
        audioFilters(
            narrationInput, musicInput, totalDuration, null, true, request.narrationDelaySeconds());
    args.addAll(
        List.of(
            "-filter_complex", String.join(";", filters), "-map", "[ameas]", "-f", "null", "-"));
    return new Plan(List.copyOf(args), totalDuration);
  }

  /**
   * Audio-only pass that measures the integrated loudness of an already-rendered file (the publish
   * quality gate checks the delivered mix really lands at -14 LUFS ±1).
   */
  public static List<String> outputLoudnessArguments(Path mediaFile) {
    return List.of(
        "-y",
        "-nostdin",
        "-hide_banner",
        "-nostats",
        "-loglevel",
        "info",
        "-i",
        mediaFile.toString(),
        "-vn",
        "-af",
        "loudnorm=" + LOUDNESS_TARGET + ":print_format=json",
        "-f",
        "null",
        "-");
  }

  /**
   * Measurements from {@link #audioLoudnessPlan} (FFmpeg's {@code loudnorm} JSON). Supplying them
   * lets the render apply a single linear gain instead of dynamic levelling, which would otherwise
   * pump the music bed up in every pause between sentences.
   */
  public record LoudnessMeasurement(
      BigDecimal inputIntegrated,
      BigDecimal inputTruePeak,
      BigDecimal inputLra,
      BigDecimal inputThreshold,
      BigDecimal targetOffset) {}

  /** Target loudness for short-form social uploads (platforms normalise down to about this). */
  private static final String LOUDNESS_TARGET = "I=-14:TP=-1.5:LRA=7";

  private static final String STEREO_AUDIO =
      "aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo";
  private static final String MUSIC_GAIN = "0.14";

  /**
   * Sidechain ducking of the music bed under speech. The 1 s release keeps the bed down through the
   * short pauses between phrases instead of swelling back up inside every gap and crowding the
   * voice.
   */
  private static final String SIDECHAIN_DUCK =
      "sidechaincompress=threshold=0.03:ratio=8:attack=20:release=1000";

  private static final String COLOUR_CONVERT = "out_color_matrix=bt709:out_range=tv";

  /** Scales and cover-crops to the frame (video clips) while converting to limited-range BT.709. */
  /**
   * The libass filter arguments for the ASS subtitle file plus the bundled fonts directory. Filter
   * option values are single-quoted and the quote/backslash characters escaped so a
   * server-generated path can never break out of its option (no user text reaches this string).
   */
  private static String assFilter(MediaRenderer.RenderRequest request) {
    StringBuilder filter = new StringBuilder("ass=filename='");
    filter.append(escapeFilterValue(request.subtitleFile().toString())).append('\'');
    if (request.fontsDir() != null) {
      filter
          .append(":fontsdir='")
          .append(escapeFilterValue(request.fontsDir().toString()))
          .append('\'');
    }
    return filter.toString();
  }

  private static String escapeFilterValue(String value) {
    return value.replace("\\", "\\\\").replace("'", "\\'");
  }

  private static String coverCrop(String width, String height) {
    return "scale="
        + width
        + ":"
        + height
        + ":force_original_aspect_ratio=increase:flags=lanczos:"
        + COLOUR_CONVERT
        + ",crop="
        + width
        + ":"
        + height;
  }

  /**
   * Upscales the frame before {@code zoompan} runs: its integer crop positions on an unscaled
   * 1080-wide frame cause visible jitter during slow zooms, and the extra headroom removes it.
   */
  private static String upscaleBeforeMotion(MotionEffect effect, String width, String height) {
    if (effect == MotionEffect.NONE) {
      return "";
    }
    return "scale=" + width + "*2:" + height + "*2:flags=lanczos";
  }

  /** Blurred, slightly dimmed backdrop of the same still so fitted images never show bars. */
  private static String blurredBackdrop(String width, String height) {
    return coverCrop(width, height) + ",gblur=sigma=24,eq=brightness=-0.08";
  }

  /** Scales the whole picture inside the frame without cropping any of it. */
  private static String fitInside(String width, String height) {
    return "scale="
        + width
        + ":"
        + height
        + ":force_original_aspect_ratio=decrease:flags=lanczos:"
        + COLOUR_CONVERT;
  }

  /** Timeline length of the scene list, including cross-fade overlap reductions. */
  private static BigDecimal timelineDuration(List<MediaRenderer.SceneInput> scenes) {
    BigDecimal total = seconds(scenes.get(0).durationSeconds());
    for (int index = 1; index < scenes.size(); index++) {
      BigDecimal current = seconds(scenes.get(index).durationSeconds());
      BigDecimal previous = seconds(scenes.get(index - 1).durationSeconds());
      BigDecimal transition =
          scenes.get(index - 1).transition() == TransitionKind.CUT
              ? BigDecimal.ZERO
              : transitionDuration(previous, current);
      total = total.add(current).subtract(transition);
    }
    return total;
  }

  /**
   * Builds the audio filter chain: narration at full level, the music bed {value MUSIC_GAIN} and
   * ducked under speech by a sidechain compressor, then loudness normalisation and a stereo,
   * timeline-length output. In measurement mode the chain stops at {@code loudnorm}'s JSON report.
   */
  private static List<String> audioFilters(
      int narrationInput,
      int musicInput,
      BigDecimal totalDuration,
      LoudnessMeasurement loudness,
      boolean measurementPass,
      BigDecimal narrationDelaySeconds) {
    List<String> filters = new ArrayList<>();
    String duration = fmt(totalDuration);
    boolean hasNarration = narrationInput >= 0;
    boolean hasMusic = musicInput >= 0;
    if (hasNarration) {
      String narration =
          "["
              + narrationInput
              + ":a]"
              + STEREO_AUDIO
              + narrationDelay(narrationDelaySeconds)
              + ",atrim=duration="
              + duration
              + ",asetpts=PTS-STARTPTS,apad=whole_dur="
              + duration;
      filters.add(hasMusic ? narration + ",asplit=2[narrA][narrSC]" : narration + "[premix]");
    }
    if (hasMusic) {
      BigDecimal fadeStart = totalDuration.subtract(BigDecimal.ONE).max(BigDecimal.ZERO);
      String music =
          "["
              + musicInput
              + ":a]atrim=duration="
              + duration
              + ",asetpts=PTS-STARTPTS,"
              + STEREO_AUDIO
              + ",volume="
              + MUSIC_GAIN
              + ",afade=t=in:d=0.4,afade=t=out:st="
              + fmt(fadeStart)
              + ":d=1";
      filters.add(music + (hasNarration ? "[mus]" : "[premix]"));
    }
    if (hasNarration && hasMusic) {
      filters.add("[mus][narrSC]" + SIDECHAIN_DUCK + "[musduck]");
      filters.add("[narrA][musduck]amix=inputs=2:duration=longest:normalize=0[premix]");
    }
    if (measurementPass) {
      filters.add("[premix]loudnorm=" + LOUDNESS_TARGET + ":print_format=json[ameas]");
    } else {
      filters.add(
          "[premix]loudnorm="
              + LOUDNESS_TARGET
              + loudnessArguments(loudness)
              + ",aresample=44100,atrim=duration="
              + duration
              + ",asetpts=PTS-STARTPTS[aout]");
    }
    return filters;
  }

  /**
   * Delays the narration by the branded welcome frame so it still starts with the first scene. The
   * music bed is not delayed: it plays over the welcome frame. Empty when there is no welcome
   * frame.
   */
  private static String narrationDelay(BigDecimal delaySeconds) {
    if (delaySeconds == null || delaySeconds.signum() <= 0) {
      return "";
    }
    long millis =
        delaySeconds
            .multiply(BigDecimal.valueOf(1000))
            .setScale(0, RoundingMode.HALF_UP)
            .longValue();
    return ",adelay=" + millis + ":all=1";
  }

  /** Extra {@code loudnorm} arguments that switch the filter to a linear (transparent) gain. */
  private static String loudnessArguments(LoudnessMeasurement loudness) {
    if (loudness == null
        || loudness.inputIntegrated() == null
        || loudness.inputTruePeak() == null
        || loudness.inputLra() == null
        || loudness.inputThreshold() == null) {
      return "";
    }
    BigDecimal offset = loudness.targetOffset() == null ? BigDecimal.ZERO : loudness.targetOffset();
    return ":measured_I="
        + fmt(loudness.inputIntegrated())
        + ":measured_TP="
        + fmt(loudness.inputTruePeak())
        + ":measured_LRA="
        + fmt(loudness.inputLra())
        + ":measured_thresh="
        + fmt(loudness.inputThreshold())
        + ":offset="
        + fmt(offset)
        + ":linear=true";
  }

  /** Extracts a small JPEG thumbnail from the rendered MP4. */
  public static List<String> thumbnailArguments(
      Path outputFile, Path thumbnailFile, int width, int height, BigDecimal durationSeconds) {
    BigDecimal seek =
        durationSeconds == null
            ? BigDecimal.ZERO
            : durationSeconds
                .divide(BigDecimal.valueOf(2), 3, RoundingMode.HALF_UP)
                .min(new BigDecimal("0.5"))
                .max(BigDecimal.ZERO);
    int thumbWidth = width >= height ? 480 : Math.min(width, 360);
    return List.of(
        "-y",
        "-nostdin",
        "-hide_banner",
        "-loglevel",
        "error",
        "-ss",
        fmt(seek),
        "-i",
        outputFile.toString(),
        "-frames:v",
        "1",
        "-vf",
        "scale=" + thumbWidth + ":-2",
        "-q:v",
        "4",
        thumbnailFile.toString());
  }

  private static BigDecimal totalDurationBefore(
      List<MediaRenderer.SceneInput> scenes,
      BigDecimal[] durations,
      BigDecimal[] transitionDurations,
      int nextSceneIndex) {
    BigDecimal total = durations[0];
    for (int i = 1; i < nextSceneIndex; i++) {
      total = total.add(durations[i]).subtract(transitionDurations[i - 1]);
    }
    return total;
  }

  private static BigDecimal transitionDuration(BigDecimal previous, BigDecimal next) {
    BigDecimal half = previous.min(next).divide(BigDecimal.valueOf(2), 3, RoundingMode.HALF_UP);
    BigDecimal capped = half.min(MAX_TRANSITION_SECONDS);
    return capped.compareTo(MIN_TRANSITION_SECONDS) < 0 ? MIN_TRANSITION_SECONDS : capped;
  }

  /**
   * Zoom/pan expressions. The zoom rate is derived from the scene length so the push-in runs for
   * the whole scene (a fixed per-frame rate exhausts its 15% budget after ~6s and then freezes).
   */
  private static String zoomExpression(
      MotionEffect effect, long frames, String width, String height, int fps) {
    String suffix = ":d=" + frames + ":s=" + width + "x" + height + ":fps=" + fps;
    String step = String.format(Locale.ROOT, "%.6f", ZOOM_RANGE / Math.max(1L, frames));
    String maxZoom = String.format(Locale.ROOT, "%.2f", 1 + ZOOM_RANGE);
    return switch (effect) {
      case SLOW_ZOOM_IN ->
          "z='min(zoom+"
              + step
              + ","
              + maxZoom
              + ")':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)'"
              + suffix;
      case SLOW_ZOOM_OUT ->
          "z='if(lte(zoom,1.0),"
              + maxZoom
              + ",max(1.001,zoom-"
              + step
              + "))':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)'"
              + suffix;
      case PAN_LEFT ->
          "z='1.10':x='(iw-iw/zoom)*(1-on/" + frames + ")':y='ih/2-(ih/zoom/2)'" + suffix;
      case PAN_RIGHT ->
          "z='1.10':x='(iw-iw/zoom)*(on/" + frames + ")':y='ih/2-(ih/zoom/2)'" + suffix;
      case NONE -> "z='1':x='0':y='0'" + suffix;
    };
  }

  /** Length of one caption cue; clamped so a cue never runs past the end of its scene. */
  private static BigDecimal cueDuration(MediaRenderer.SubtitleCue cue, BigDecimal sceneDuration) {
    BigDecimal start = seconds(cue.startSeconds());
    BigDecimal remaining = sceneDuration.subtract(start).max(BigDecimal.ZERO);
    BigDecimal length = seconds(cue.endSeconds()).subtract(start);
    if (length.signum() <= 0) {
      return remaining.signum() > 0 ? remaining : sceneDuration;
    }
    return remaining.signum() > 0 && length.compareTo(remaining) > 0 ? remaining : length;
  }

  private static BigDecimal seconds(BigDecimal value) {
    return value.setScale(3, RoundingMode.HALF_UP);
  }

  static String fmt(BigDecimal value) {
    BigDecimal normalized = value.setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
    if (normalized.scale() < 0) {
      normalized = normalized.setScale(0);
    }
    return normalized.toPlainString();
  }
}
