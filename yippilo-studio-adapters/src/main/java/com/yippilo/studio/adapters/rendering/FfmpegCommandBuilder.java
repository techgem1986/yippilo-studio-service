package com.yippilo.studio.adapters.rendering;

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

  private FfmpegCommandBuilder() {}

  public static Plan videoPlan(MediaRenderer.RenderRequest request) {
    List<MediaRenderer.SceneInput> scenes = request.scenes();
    if (scenes == null || scenes.isEmpty()) {
      throw new IllegalArgumentException("At least one scene is required to plan a render.");
    }
    int fps = request.fps();
    List<String> args = new ArrayList<>();
    args.addAll(List.of("-y", "-nostdin", "-hide_banner", "-loglevel", "error"));
    int inputCount = 0;
    int[] videoInput = new int[scenes.size()];
    int[] subtitleInput = new int[scenes.size()];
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
      if (scene.subtitleImage() != null) {
        args.addAll(
            List.of(
                "-loop",
                "1",
                "-framerate",
                String.valueOf(fps),
                "-t",
                fmt(duration),
                "-i",
                scene.subtitleImage().toString()));
        subtitleInput[i] = inputCount++;
      } else {
        subtitleInput[i] = -1;
      }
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
    List<String> filters = new ArrayList<>();
    for (int i = 0; i < scenes.size(); i++) {
      MediaRenderer.SceneInput scene = scenes.get(i);
      String dur = fmt(durations[i]);
      String sceneLabel = "s" + i;
      StringBuilder chain = new StringBuilder("[" + videoInput[i] + ":v]");
      if (scene.visualType() == VisualType.IMAGE && scene.motionEffect() != MotionEffect.NONE) {
        long frames =
            Math.max(
                1L,
                durations[i]
                    .multiply(BigDecimal.valueOf(fps))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValue());
        chain
            .append("scale=")
            .append(width)
            .append(":")
            .append(height)
            .append(":force_original_aspect_ratio=increase,crop=")
            .append(width)
            .append(":")
            .append(height)
            .append(",zoompan=")
            .append(zoomExpression(scene.motionEffect(), frames, width, height, fps))
            .append(",fps=")
            .append(fps)
            .append(",settb=AVTB,trim=duration=")
            .append(dur)
            .append(",setpts=PTS-STARTPTS,format=yuv420p,setsar=1");
      } else {
        chain
            .append("scale=")
            .append(width)
            .append(":")
            .append(height)
            .append(":force_original_aspect_ratio=increase,crop=")
            .append(width)
            .append(":")
            .append(height)
            .append(",fps=")
            .append(fps)
            .append(",format=yuv420p,settb=AVTB,tpad=stop_mode=clone:stop_duration=")
            .append(dur)
            .append(",trim=duration=")
            .append(dur)
            .append(",setpts=PTS-STARTPTS,setsar=1");
      }
      if (subtitleInput[i] >= 0) {
        String baseLabel = "vbase" + i;
        filters.add(chain + "[" + baseLabel + "]");
        filters.add("[" + subtitleInput[i] + ":v]format=rgba[sub" + i + "]");
        filters.add(
            "["
                + baseLabel
                + "][sub"
                + i
                + "]overlay=0:0:format=auto:shortest=0["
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
    if (watermarkInput >= 0) {
      filters.add("[" + watermarkInput + ":v]format=rgba[wm]");
      filters.add("[" + previousLabel + "][wm]overlay=0:0:format=auto:shortest=0[vfinal]");
      finalVideoLabel = "vfinal";
    }
    String audioLabel = null;
    if (narrationInput >= 0 || musicInput >= 0) {
      if (narrationInput >= 0) {
        filters.add(
            "["
                + narrationInput
                + ":a]atrim=duration="
                + fmt(totalDuration)
                + ",asetpts=PTS-STARTPTS,apad=whole_dur="
                + fmt(totalDuration)
                + "[narr]");
      }
      if (musicInput >= 0) {
        BigDecimal fadeStart = totalDuration.subtract(BigDecimal.ONE).max(BigDecimal.ZERO);
        filters.add(
            "["
                + musicInput
                + ":a]atrim=duration="
                + fmt(totalDuration)
                + ",asetpts=PTS-STARTPTS,volume=0.25,afade=t=out:st="
                + fmt(fadeStart)
                + ":d=1[mus]");
      }
      if (narrationInput >= 0 && musicInput >= 0) {
        filters.add("[narr][mus]amix=inputs=2:duration=longest:normalize=0[aout]");
      } else if (narrationInput >= 0) {
        filters.add("[narr]anull[aout]");
      } else {
        filters.add("[mus]anull[aout]");
      }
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
    args.addAll(
        List.of("-pix_fmt", "yuv420p", "-movflags", "+faststart", "-r", String.valueOf(fps)));
    if (audioLabel != null) {
      args.addAll(List.of("-c:a", "aac", "-b:a", "128k", "-ar", "44100"));
    }
    args.addAll(List.of("-t", fmt(totalDuration)));
    args.add(request.outputFile().toString());
    return new Plan(List.copyOf(args), totalDuration);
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

  private static String zoomExpression(
      MotionEffect effect, long frames, String width, String height, int fps) {
    String suffix = ":d=" + frames + ":s=" + width + "x" + height + ":fps=" + fps;
    return switch (effect) {
      case SLOW_ZOOM_IN ->
          "z='min(zoom+0.0008,1.15)':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)'" + suffix;
      case SLOW_ZOOM_OUT ->
          "z='if(lte(zoom,1.0),1.15,max(1.001,zoom-0.0008))'"
              + ":x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)'"
              + suffix;
      case PAN_LEFT ->
          "z='1.10':x='(iw-iw/zoom)*(1-on/" + frames + ")':y='ih/2-(ih/zoom/2)'" + suffix;
      case PAN_RIGHT ->
          "z='1.10':x='(iw-iw/zoom)*(on/" + frames + ")':y='ih/2-(ih/zoom/2)'" + suffix;
      case NONE -> "z='1':x='0':y='0'" + suffix;
    };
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
