package com.yippilo.studio.adapters.rendering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.yippilo.studio.application.video.AssSubtitleWriter;
import com.yippilo.studio.application.video.CaptionPlan;
import com.yippilo.studio.application.video.NarrationTimeline;
import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.domain.video.TransitionKind;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hand-labelled timing baseline (P0.1, REQ-VQ-05): every word of the fixture is a tone burst
 * written at exactly the offset its label claims, so the labels are ground truth by construction.
 * Real {@code ffprobe} / {@code silencedetect} read the WAV back, and the pipeline has to place:
 *
 * <ul>
 *   <li>the narration duration within 50 ms of the label;
 *   <li>every labelled scene cut within the 200 ms target (as the pause the audio really has);
 *   <li>every caption cue start on a labelled word start, still inside 200 ms after the ASS writer
 *       snaps the windows to centiseconds.
 * </ul>
 *
 * Assertion messages carry the measured coverage, so a drifted word is reported, not hidden.
 */
@Tag("integration")
@Tag("phase-4")
class TimingBaselineIT {

  private static final BigDecimal TOLERANCE = new BigDecimal("0.200");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private record Word(String text, int startMs, int endMs) {}

  private record Baseline(
      int sampleRate,
      double amplitude,
      int durationMs,
      List<BigDecimal> sceneCuts,
      List<BigDecimal> plannedSceneSeconds,
      List<Word> words) {

    BigDecimal durationSeconds() {
      return seconds(durationMs / 1000.0);
    }
  }

  private static BigDecimal seconds(double value) {
    return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP);
  }

  private static List<BigDecimal> decimals(JsonNode array, double divisor) {
    List<BigDecimal> values = new ArrayList<>();
    for (JsonNode item : array) {
      values.add(seconds(item.asDouble() / divisor));
    }
    return values;
  }

  private static Baseline load() throws IOException {
    try (var stream =
        TimingBaselineIT.class.getResourceAsStream("/fixtures/timing-baseline.json")) {
      JsonNode root = JSON.readTree(stream.readAllBytes());
      List<Word> words = new ArrayList<>();
      for (JsonNode word : root.get("words")) {
        words.add(
            new Word(
                word.get("text").asText(), word.get("startMs").asInt(), word.get("endMs").asInt()));
      }
      return new Baseline(
          root.get("sampleRate").asInt(),
          root.get("amplitude").asDouble(),
          root.get("durationMs").asInt(),
          decimals(root.get("sceneCutMs"), 1000.0),
          decimals(root.get("plannedSceneSeconds"), 1.0),
          words);
    }
  }

  @Test
  void thePipelinePlacesEveryLabelledWordAndSceneCutWithinTwoHundredMilliseconds()
      throws IOException, InterruptedException {
    assumeTrue(ffmpegAvailable(), "ffmpeg/ffprobe are not installed on this machine");
    Baseline baseline = load();
    Path dir = Files.createTempDirectory("timing-baseline");
    try {
      Path wav = dir.resolve("narration.wav");
      Files.write(wav, toneBursts(baseline));
      FfmpegMediaRenderer renderer =
          new FfmpegMediaRenderer(
              new FfmpegMediaRenderer.Settings("ffmpeg", "ffprobe", Duration.ofMinutes(1)));

      // 1. What the audio really is, read back by ffprobe and silencedetect.
      BigDecimal measuredDuration = renderer.audioDurationSeconds(wav);
      assertThat(measuredDuration.subtract(baseline.durationSeconds()).abs())
          .as("ffprobe duration of the labelled narration")
          .isLessThanOrEqualTo(new BigDecimal("0.050"));
      List<MediaRenderer.SpeechPause> pauses = renderer.speechPauses(wav);
      assertThat(pauses)
          .as("the labelled gaps are the pauses the detector finds")
          .hasSizeGreaterThanOrEqualTo(2);

      // 2. Scene cuts snap to those pauses.
      List<TransitionKind> transitions =
          List.of(TransitionKind.CUT, TransitionKind.CUT, TransitionKind.CUT);
      List<BigDecimal> durations =
          NarrationTimeline.align(
              baseline.plannedSceneSeconds(), transitions, measuredDuration, pauses, null);
      List<BigDecimal> sceneStarts = NarrationTimeline.sceneStarts(durations, transitions);
      List<String> cutMisses = new ArrayList<>();
      int cutHits = 0;
      for (int index = 0; index < baseline.sceneCuts().size(); index++) {
        BigDecimal measured = sceneStarts.get(index + 1);
        BigDecimal drift = measured.subtract(baseline.sceneCuts().get(index)).abs();
        if (drift.compareTo(TOLERANCE) <= 0) {
          cutHits++;
        } else {
          cutMisses.add(
              "cut "
                  + (index + 1)
                  + " measured "
                  + measured
                  + "s, labelled "
                  + baseline.sceneCuts().get(index)
                  + "s ("
                  + drift
                  + "s off)");
        }
      }
      assertThat(cutMisses)
          .as(
              "scene cuts within the 200 ms target (%d/%d hit)",
              cutHits, baseline.sceneCuts().size())
          .isEmpty();

      // 3. Caption cues: each scene's cues start on its labelled words, kept in order and
      // exclusive.
      int wordsPerScene = 3;
      int wordHits = 0;
      List<String> wordMisses = new ArrayList<>();
      List<AssSubtitleWriter.TimedCue> written = new ArrayList<>();
      for (int scene = 0; scene < durations.size(); scene++) {
        int from = scene * wordsPerScene;
        int to = Math.min(baseline.words().size(), from + wordsPerScene);
        List<Word> sceneWords = baseline.words().subList(from, to);
        BigDecimal sceneStart = sceneStarts.get(scene);
        BigDecimal sceneLength =
            (scene + 1 < sceneStarts.size()
                    ? sceneStarts.get(scene + 1)
                    : sceneStart.add(durations.get(scene)))
                .subtract(sceneStart)
                .max(new BigDecimal("0.5"));
        List<BigDecimal> relativeStarts =
            sceneWords.stream()
                .map(word ->
                    seconds(word.startMs() / 1000.0).subtract(sceneStart).max(BigDecimal.ZERO))
                .toList();
        String text = String.join(" ", sceneWords.stream().map(Word::text).toList());
        for (CaptionPlan.Cue cue :
            CaptionPlan.cues(text, sceneLength, CaptionPlan.DEFAULT_FIT, relativeStarts)) {
          written.add(
              new AssSubtitleWriter.TimedCue(
                  cue.text(),
                  sceneStart.add(cue.startSeconds()),
                  sceneStart.add(cue.endSeconds()),
                  List.of()));
        }
        // Every labelled word of the scene is covered by some cue, and each cue starts within the
        // tolerance of a labelled word start of that scene.
        List<AssSubtitleWriter.TimedCue> exclusive =
            AssSubtitleWriter.exclusive(
                written.subList(
                    written.size()
                        - CaptionPlan.cues(
                                text, sceneLength, CaptionPlan.DEFAULT_FIT, relativeStarts)
                            .size(),
                    written.size()));
        for (AssSubtitleWriter.TimedCue cue : exclusive) {
          boolean nearLabel =
              sceneWords.stream()
                  .anyMatch(word ->
                      cue.startSeconds()
                              .subtract(seconds(word.startMs() / 1000.0))
                              .abs()
                              .compareTo(TOLERANCE)
                          <= 0);
          if (nearLabel) {
            wordHits++;
          } else {
            wordMisses.add(
                "cue \""
                    + cue.text()
                    + "\" starts at "
                    + cue.startSeconds()
                    + "s (no labelled word near it)");
          }
        }
      }
      String narration = String.join(" ", baseline.words().stream().map(Word::text).toList());
      assertThat(String.join(" ", written.stream().map(AssSubtitleWriter.TimedCue::text).toList()))
          .as("captions preserve the ordered spoken text")
          .isEqualTo(narration);
      assertThat(wordMisses)
          .as("caption cues within the 200 ms target (%d cues near a label)", wordHits)
          .isEmpty();
      List<AssSubtitleWriter.TimedCue> all = AssSubtitleWriter.exclusive(written);
      for (int index = 1; index < all.size(); index++) {
        assertThat(all.get(index).startSeconds())
            .as("cue %d does not overlap cue %d after centisecond snapping", index, index - 1)
            .isGreaterThanOrEqualTo(all.get(index - 1).endSeconds());
      }
    } finally {
      deleteTree(dir);
    }
  }

  /**
   * Writes the labelled narration: a 16-bit mono WAV with one 440 Hz tone burst per labelled word
   * at exactly its labelled offsets and silence everywhere else, so the labels are ground truth.
   */
  private static byte[] toneBursts(Baseline baseline) {
    int sampleRate = baseline.sampleRate();
    int total = (int) Math.round(baseline.durationMs() / 1000.0 * sampleRate);
    double[] samples = new double[total];
    for (Word word : baseline.words()) {
      int from = (int) Math.round(word.startMs() / 1000.0 * sampleRate);
      int to = Math.min(total, (int) Math.round(word.endMs() / 1000.0 * sampleRate));
      for (int index = from; index < to; index++) {
        samples[index] =
            baseline.amplitude() * Math.sin(2.0 * Math.PI * 440.0 * (index - from) / sampleRate);
      }
    }
    byte[] pcm = new byte[total * 2];
    for (int index = 0; index < total; index++) {
      short value = (short) Math.round(samples[index] * 32767);
      pcm[index * 2] = (byte) (value & 0xFF);
      pcm[index * 2 + 1] = (byte) ((value >> 8) & 0xFF);
    }
    ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
    header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
    header.putInt(36 + pcm.length);
    header.put("WAVE".getBytes(StandardCharsets.US_ASCII));
    header.put("fmt ".getBytes(StandardCharsets.US_ASCII));
    header.putInt(16);
    header.putShort((short) 1);
    header.putShort((short) 1);
    header.putInt(sampleRate);
    header.putInt(sampleRate * 2);
    header.putShort((short) 2);
    header.putShort((short) 16);
    header.put("data".getBytes(StandardCharsets.US_ASCII));
    header.putInt(pcm.length);
    ByteArrayOutputStream out = new ByteArrayOutputStream(44 + pcm.length);
    out.writeBytes(header.array());
    out.writeBytes(pcm);
    return out.toByteArray();
  }

  private static boolean ffmpegAvailable() {
    try {
      Process ffmpeg = new ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start();
      ffmpeg.getInputStream().readAllBytes();
      Process ffprobe = new ProcessBuilder("ffprobe", "-version").redirectErrorStream(true).start();
      ffprobe.getInputStream().readAllBytes();
      return ffmpeg.waitFor() == 0 && ffprobe.waitFor() == 0;
    } catch (IOException | InterruptedException exception) {
      return false;
    }
  }

  private static void deleteTree(Path dir) throws IOException {
    try (var paths = Files.walk(dir)) {
      paths
          .sorted(java.util.Comparator.reverseOrder())
          .forEach(path -> {
            try {
              Files.deleteIfExists(path);
            } catch (IOException ignored) {
              // best-effort cleanup
            }
          });
    }
  }
}
