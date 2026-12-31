package com.yippilo.studio.adapters.rendering;

import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.application.video.port.RenderException;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FFmpeg implementation of the {@link MediaRenderer} port (T044). Runs the FFmpeg CLI with
 * server-built arguments and a bounded timeout, validates the MP4 with ffprobe (H.264 video,
 * expected dimensions, duration tolerance and AAC audio when tracks were mixed) and extracts a JPEG
 * thumbnail. No shell is involved and process output is bounded and free of credentials.
 */
public class FfmpegMediaRenderer implements MediaRenderer {

  /** Executable locations and the bounded per-process timeout. */
  public record Settings(String ffmpegPath, String ffprobePath, Duration timeout) {
    public Settings {
      if (ffmpegPath == null || ffmpegPath.isBlank()) {
        throw new IllegalArgumentException("ffmpegPath is required");
      }
      if (ffprobePath == null || ffprobePath.isBlank()) {
        throw new IllegalArgumentException("ffprobePath is required");
      }
      if (timeout == null || timeout.isZero() || timeout.isNegative()) {
        throw new IllegalArgumentException("timeout must be positive");
      }
    }
  }

  private record ProcessResult(int exitCode, String output) {}

  private record ProbedVideo(BigDecimal durationSeconds, int width, int height, boolean hasAudio) {}

  private final Settings settings;
  private final JsonMapper json = JsonMapper.builder().build();

  public FfmpegMediaRenderer(Settings settings) {
    this.settings = settings;
  }

  @Override
  public RenderResult render(RenderRequest request) {
    FfmpegCommandBuilder.Plan plan =
        FfmpegCommandBuilder.videoPlan(request, measureLoudness(request));
    List<String> command = new ArrayList<>();
    command.add(settings.ffmpegPath());
    command.addAll(plan.arguments());
    runProcess(command, "FFmpeg render");
    if (!Files.isRegularFile(request.outputFile())) {
      throw new RenderException(
          "FFMPEG_FAILED", "FFmpeg finished without producing an output file.");
    }
    ProbedVideo probed = probe(request, plan.expectedDurationSeconds());
    List<String> thumbnailCommand = new ArrayList<>();
    thumbnailCommand.add(settings.ffmpegPath());
    thumbnailCommand.addAll(
        FfmpegCommandBuilder.thumbnailArguments(
            request.outputFile(),
            request.thumbnailFile(),
            request.width(),
            request.height(),
            probed.durationSeconds()));
    runProcess(thumbnailCommand, "thumbnail extraction");
    if (!Files.isRegularFile(request.thumbnailFile())) {
      throw new RenderException(
          "RENDER_VALIDATION_FAILED", "The render thumbnail was not produced.");
    }
    return new RenderResult(
        request.outputFile(),
        request.thumbnailFile(),
        probed.durationSeconds(),
        probed.width(),
        probed.height(),
        probed.hasAudio(),
        probed.hasAudio() ? measureOutputLoudness(request.outputFile()) : null);
  }

  /** Integrated loudness of the rendered output in LUFS, or null when it cannot be measured. */
  private BigDecimal measureOutputLoudness(Path outputFile) {
    try {
      List<String> command = new ArrayList<>();
      command.add(settings.ffmpegPath());
      command.addAll(FfmpegCommandBuilder.outputLoudnessArguments(outputFile));
      FfmpegCommandBuilder.LoudnessMeasurement measurement =
          parseLoudness(runProcess(command, "output loudness measurement").output());
      return measurement == null ? null : measurement.inputIntegrated();
    } catch (RenderException exception) {
      return null;
    }
  }

  /**
   * Measures the loudness of the final mix (pass 1 of two-pass loudness normalisation). Returns
   * {@code null} when the request has no audio or the measurement pass cannot be read, in which
   * case the render falls back to peak limiting only.
   */
  private FfmpegCommandBuilder.LoudnessMeasurement measureLoudness(RenderRequest request) {
    FfmpegCommandBuilder.Plan measurementPlan;
    try {
      measurementPlan = FfmpegCommandBuilder.audioLoudnessPlan(request);
    } catch (RuntimeException exception) {
      return null;
    }
    if (measurementPlan == null) {
      return null;
    }
    List<String> command = new ArrayList<>();
    command.add(settings.ffmpegPath());
    command.addAll(measurementPlan.arguments());
    try {
      return parseLoudness(runProcess(command, "loudness measurement").output());
    } catch (RenderException exception) {
      return null;
    }
  }

  private FfmpegCommandBuilder.LoudnessMeasurement parseLoudness(String output) {
    Matcher matcher = Pattern.compile("\\{[^{}]*\"input_i\"[^{}]*\\}").matcher(output);
    if (!matcher.find()) {
      return null;
    }
    try {
      JsonNode node = json.readTree(matcher.group());
      FfmpegCommandBuilder.LoudnessMeasurement measurement =
          new FfmpegCommandBuilder.LoudnessMeasurement(
              decimal(text(node, "input_i")),
              decimal(text(node, "input_tp")),
              decimal(text(node, "input_lra")),
              decimal(text(node, "input_thresh")),
              decimal(text(node, "target_offset")));
      return measurement.inputIntegrated() == null ? null : measurement;
    } catch (RuntimeException exception) {
      return null;
    }
  }

  @Override
  public BigDecimal audioDurationSeconds(Path audioFile) {
    ProcessResult result =
        runProcess(
            List.of(
                settings.ffprobePath(),
                "-v",
                "error",
                "-show_entries",
                "format=duration",
                "-of",
                "default=noprint_wrappers=1:nokey=1",
                audioFile.toString()),
            "audio duration probe");
    BigDecimal duration = decimal(result.output().trim());
    if (duration == null || duration.signum() <= 0) {
      throw new RenderException(
          "RENDER_AUDIO_UNREADABLE", "The narration track has no readable duration.");
    }
    return duration;
  }

  @Override
  public List<SpeechPause> speechPauses(Path audioFile) {
    ProcessResult result =
        runProcess(
            List.of(
                settings.ffmpegPath(),
                "-nostdin",
                "-hide_banner",
                "-nostats",
                "-loglevel",
                "info",
                "-i",
                audioFile.toString(),
                "-af",
                "silencedetect=noise=-35dB:d=0.25",
                "-f",
                "null",
                "-"),
            "speech pause detection");
    List<SpeechPause> pauses = new ArrayList<>();
    Matcher matcher =
        Pattern.compile("silence_(start|end):\\s*(-?[0-9.]+)").matcher(result.output());
    BigDecimal start = null;
    while (matcher.find()) {
      BigDecimal value = decimal(matcher.group(2));
      if (value == null || value.signum() < 0) {
        continue;
      }
      if ("start".equals(matcher.group(1))) {
        start = value;
      } else if (start != null) {
        if (value.compareTo(start) > 0) {
          pauses.add(new SpeechPause(start, value));
        }
        start = null;
      }
    }
    return pauses;
  }

  private ProbedVideo probe(RenderRequest request, BigDecimal expectedDurationSeconds) {
    List<String> command =
        List.of(
            settings.ffprobePath(),
            "-v",
            "error",
            "-print_format",
            "json",
            "-show_format",
            "-show_streams",
            request.outputFile().toString());
    ProcessResult result = runProcess(command, "ffprobe validation");
    JsonNode root;
    try {
      root = json.readTree(result.output());
    } catch (RuntimeException exception) {
      throw new RenderException(
          "RENDER_VALIDATION_FAILED", "ffprobe did not return valid JSON for the rendered output.");
    }
    JsonNode streams = root.get("streams");
    Integer width = null;
    Integer height = null;
    String videoCodec = null;
    String audioCodec = null;
    boolean videoFound = false;
    if (streams != null && streams.isArray()) {
      for (JsonNode stream : streams) {
        String type = text(stream, "codec_type");
        if ("video".equals(type) && !videoFound) {
          videoCodec = text(stream, "codec_name");
          width = intValue(stream, "width");
          height = intValue(stream, "height");
          videoFound = true;
        } else if ("audio".equals(type) && audioCodec == null) {
          audioCodec = text(stream, "codec_name");
        }
      }
    }
    if (!videoFound) {
      throw new RenderException(
          "RENDER_VALIDATION_FAILED", "The rendered output has no video stream.");
    }
    if (!"h264".equals(videoCodec)) {
      throw new RenderException(
          "RENDER_VALIDATION_FAILED",
          "The rendered video stream is not H.264 (" + videoCodec + ").");
    }
    if (width == null || height == null || width != request.width() || height != request.height()) {
      throw new RenderException(
          "RENDER_VALIDATION_FAILED",
          "The rendered video dimensions do not match the requested preset (expected "
              + request.width()
              + "x"
              + request.height()
              + ").");
    }
    boolean audioExpected = request.musicFile() != null || request.narrationFile() != null;
    boolean hasAudio = audioCodec != null;
    if (audioExpected) {
      if (!hasAudio) {
        throw new RenderException(
            "RENDER_VALIDATION_FAILED",
            "The rendered output is missing the expected audio stream.");
      }
      if (!"aac".equals(audioCodec)) {
        throw new RenderException(
            "RENDER_VALIDATION_FAILED",
            "The rendered audio stream is not AAC (" + audioCodec + ").");
      }
    }
    JsonNode format = root.get("format");
    BigDecimal duration = decimal(text(format, "duration"));
    if (duration == null || duration.signum() <= 0) {
      throw new RenderException(
          "RENDER_VALIDATION_FAILED", "The rendered output has no readable duration.");
    }
    BigDecimal tolerance =
        expectedDurationSeconds.multiply(new BigDecimal("0.12")).max(new BigDecimal("0.75"));
    if (duration.subtract(expectedDurationSeconds).abs().compareTo(tolerance) > 0) {
      throw new RenderException(
          "RENDER_VALIDATION_FAILED",
          "The rendered duration "
              + duration.setScale(2, RoundingMode.HALF_UP).toPlainString()
              + "s does not match the timeline "
              + expectedDurationSeconds.setScale(2, RoundingMode.HALF_UP).toPlainString()
              + "s.");
    }
    return new ProbedVideo(duration.setScale(3, RoundingMode.HALF_UP), width, height, hasAudio);
  }

  private ProcessResult runProcess(List<String> command, String action) {
    Process process;
    try {
      process = new ProcessBuilder(command).redirectErrorStream(true).start();
    } catch (IOException exception) {
      throw new RenderException(
          "FFMPEG_NOT_AVAILABLE", "The FFmpeg executable could not be started for " + action + ".");
    }
    StringBuilder output = new StringBuilder();
    Thread drainer =
        new Thread(
            () -> {
              try (InputStream input = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int read;
                while ((read = input.read(buffer)) != -1) {
                  synchronized (output) {
                    if (output.length() < 8000) {
                      output.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
                    }
                  }
                }
              } catch (IOException ignored) {
                // The process ended; captured output stays bounded.
              }
            },
            "ffmpeg-output");
    drainer.setDaemon(true);
    drainer.start();
    boolean finished;
    try {
      finished = process.waitFor(settings.timeout().toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException exception) {
      process.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new RenderException("FFMPEG_FAILED", action + " was interrupted.");
    }
    if (!finished) {
      process.destroyForcibly();
      throw new RenderException(
          "FFMPEG_TIMEOUT", action + " timed out after " + settings.timeout().toSeconds() + "s.");
    }
    try {
      drainer.join(2000);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
    int exitCode = process.exitValue();
    String text;
    synchronized (output) {
      text = output.toString().replaceAll("\\s+", " ").trim();
    }
    if (exitCode != 0) {
      if (exitCode == 137 || exitCode == 134 || exitCode == 9) {
        // SIGKILL/SIGABRT: in a container this is the kernel OOM killer reaping FFmpeg.
        throw new RenderException(
            "RENDER_OUT_OF_MEMORY",
            "FFmpeg was killed while "
                + action
                + " (exit "
                + exitCode
                + "), which usually means the render exceeded the container memory limit."
                + " Lower the render quality/resolution or give the worker more memory.");
      }
      String tail = text.length() > 240 ? text.substring(text.length() - 240) : text;
      throw new RenderException(
          "FFMPEG_FAILED",
          action + " failed (exit " + exitCode + ")" + (tail.isEmpty() ? "." : ": " + tail));
    }
    return new ProcessResult(exitCode, text);
  }

  private static String text(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asText();
  }

  private static Integer intValue(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asInt();
  }

  private static BigDecimal decimal(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return new BigDecimal(value.trim());
    } catch (NumberFormatException exception) {
      return null;
    }
  }
}
