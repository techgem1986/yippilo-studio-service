package com.yippilo.studio.adapters.rendering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.yippilo.studio.application.video.AssSubtitleWriter;
import com.yippilo.studio.application.video.CaptionFonts;
import com.yippilo.studio.application.video.TextOverlayRenderer;
import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.domain.video.CaptionStyleCatalog;
import com.yippilo.studio.domain.video.MotionEffect;
import com.yippilo.studio.domain.video.RenderQuality;
import com.yippilo.studio.domain.video.TransitionKind;
import com.yippilo.studio.domain.video.VisualType;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Real-FFmpeg regression fixture for the render pipeline (P0.1/T001, T014). It builds a small,
 * fully deterministic timeline — two distinct stills, one cross-fade, a narration tone and an ASS
 * caption file — renders it with the production {@link FfmpegMediaRenderer} and then checks the
 * delivered MP4 and the cues the renderer was given:
 *
 * <ul>
 *   <li>the output is H.264/AAC at the requested 9:16 size and has the planned length;
 *   <li>no two caption cues share the screen and the cues are ordered (REQ-VQ-05, REQ-VQ-06);
 *   <li>the mix is normalised towards the -14 LUFS target;
 *   <li>the first and last frames are not black — an intro/outro that renders empty would pass a
 *       duration check while showing nothing (REQ-VQ-07).
 * </ul>
 *
 * <p>It needs a real {@code ffmpeg}/{@code ffprobe}; it is tagged {@code integration} so the
 * default {@code ./mvnw verify} stays fast, and it skips itself when the binaries are missing
 * instead of failing a machine that cannot run it. Run it with {@code ./mvnw -Pintegration
 * -Dgroups=phase-4 verify}.
 */
@Tag("integration")
@Tag("phase-4")
class FfmpegRenderFixtureIT {

  private static final int WIDTH = 1080;
  private static final int HEIGHT = 1920;
  private static final int FPS = 30;
  private static final BigDecimal SCENE_SECONDS = new BigDecimal("3.000");
  private static final BigDecimal FADE_SECONDS = new BigDecimal("0.500");

  private static Path workDir;
  private static boolean ffmpegAvailable;
  private static boolean libassAvailable;
  private static final TextOverlayRenderer overlay = new TextOverlayRenderer();

  @BeforeAll
  static void prepare() throws IOException {
    ffmpegAvailable = binaryExists("ffmpeg") && binaryExists("ffprobe");
    if (ffmpegAvailable) {
      workDir = Files.createTempDirectory("ffmpeg-render-fixture");
      libassAvailable = ffmpegHasFilter("ass");
    }
  }

  /** True when this FFmpeg build can burn an ASS document (libass compiled in). */
  private static boolean ffmpegHasFilter(String filter) {
    try {
      Process process =
          new ProcessBuilder("ffmpeg", "-hide_banner", "-filters")
              .redirectErrorStream(true)
              .start();
      String filters = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      process.waitFor();
      return filters.contains(" " + filter + " ");
    } catch (IOException | InterruptedException exception) {
      return false;
    }
  }

  @AfterAll
  static void cleanup() throws IOException {
    if (workDir == null || !Files.exists(workDir)) {
      return;
    }
    try (Stream<Path> paths = Files.walk(workDir)) {
      paths
          .sorted(Comparator.reverseOrder())
          .forEach(path -> {
            try {
              Files.deleteIfExists(path);
            } catch (IOException ignored) {
              // Best-effort cleanup of the fixture scratch directory.
            }
          });
    }
  }

  @Test
  void rendersAPortraitVideoWithExclusiveOrderedCaptionsAndRealFirstAndLastFrames()
      throws IOException, InterruptedException {
    assumeTrue(ffmpegAvailable, "ffmpeg/ffprobe are not installed on this machine");

    Path firstStill = still("scene-1.png", "0x203050");
    Path secondStill = still("scene-2.png", "0x502030");
    Path narration = tone("narration.wav", SCENE_SECONDS.multiply(BigDecimal.valueOf(2)));
    Path fontsDir = CaptionFonts.materialize(workDir.resolve("fonts"));
    Path subtitleFile = workDir.resolve("captions.ass");
    Files.writeString(
        subtitleFile,
        AssSubtitleWriter.write(
            cues(),
            CaptionStyleCatalog.resolve("karaoke", null),
            WIDTH,
            HEIGHT,
            "The Dragon Who Forgot",
            BigDecimal.ZERO,
            new BigDecimal("2.000")),
        StandardCharsets.UTF_8);

    Path outputFile = workDir.resolve("output.mp4");
    Path thumbnailFile = workDir.resolve("thumbnail.jpg");
    MediaRenderer.RenderRequest request =
        new MediaRenderer.RenderRequest(
            workDir,
            WIDTH,
            HEIGHT,
            FPS,
            RenderQuality.DRAFT,
            List.of(
                new MediaRenderer.SceneInput(
                    firstStill,
                    VisualType.IMAGE,
                    SCENE_SECONDS,
                    MotionEffect.NONE,
                    TransitionKind.FADE,
                    List.of(),
                    true),
                new MediaRenderer.SceneInput(
                    secondStill,
                    VisualType.IMAGE,
                    SCENE_SECONDS,
                    MotionEffect.NONE,
                    TransitionKind.CUT,
                    List.of(),
                    true)),
            null,
            narration,
            null,
            outputFile,
            thumbnailFile,
            // The worker image's FFmpeg is built with libass; a developer build without it still
            // renders the timeline (the cue document is asserted either way, only the burn-in step
            // is skipped), so the fixture never fails a machine that cannot burn subtitles.
            libassAvailable ? subtitleFile : null,
            fontsDir);
    FfmpegMediaRenderer renderer =
        new FfmpegMediaRenderer(
            new FfmpegMediaRenderer.Settings("ffmpeg", "ffprobe", Duration.ofMinutes(2)));

    MediaRenderer.RenderResult result = renderer.render(request);

    // Geometry, format and length of the delivered file.
    assertThat(result.width()).isEqualTo(WIDTH);
    assertThat(result.height()).isEqualTo(HEIGHT);
    assertThat(result.hasAudio()).isTrue();
    BigDecimal expectedSeconds =
        SCENE_SECONDS.multiply(BigDecimal.valueOf(2)).subtract(FADE_SECONDS);
    assertThat(result.durationSeconds()).isNotNull();
    assertThat(result.durationSeconds().subtract(expectedSeconds).abs())
        .as("the cross-fade shortens the timeline by %s s", FADE_SECONDS)
        .isLessThanOrEqualTo(new BigDecimal("0.75"));
    assertThat(ffprobe(outputFile)).contains("h264").contains("aac").contains("yuv420p");
    assertThat(Files.size(outputFile)).isGreaterThan(10_000L);
    assertThat(Files.size(thumbnailFile)).isGreaterThan(1_000L);

    // The mix is normalised towards -14 LUFS: a render that skipped the loudness pass lands far
    // off.
    if (result.integratedLoudness() != null) {
      assertThat(result.integratedLoudness().subtract(new BigDecimal("-14")).abs())
          .as("integrated loudness %s LUFS", result.integratedLoudness())
          .isLessThanOrEqualTo(new BigDecimal("2.0"));
    }

    // The subtitle file as written: ordered, exclusive, every spoken word still present.
    String ass = Files.readString(subtitleFile, StandardCharsets.UTF_8);
    List<BigDecimal[]> windows = dialogueWindows(ass);
    assertThat(windows).hasSize(9);
    for (int index = 1; index < windows.size(); index++) {
      assertThat(windows.get(index)[0])
          .as("cue %d starts after the previous cue ends (no two captions at once)", index)
          .isGreaterThanOrEqualTo(windows.get(index - 1)[1]);
    }
    assertThat(ass).contains("The").contains("dragon").contains("breathe").contains("nothing");

    // The first and the last frame are real pictures, not black frames.
    assertThat(meanFrameLuma(outputFile, BigDecimal.ZERO)).isGreaterThan(5.0);
    assertThat(meanFrameLuma(outputFile, result.durationSeconds().subtract(new BigDecimal("0.2"))))
        .isGreaterThan(5.0);
  }

  private static AssSubtitleWriter.TimedWord word(String text, String start, String end) {
    return new AssSubtitleWriter.TimedWord(text, new BigDecimal(start), new BigDecimal(end));
  }

  /**
   * The opening policy and the end card in real frames (P1.2, REQ-VQ-07): a story-first render
   * shows the first scene from the very first frame, an opt-in welcome frame replaces it, and the
   * closing "Like & Follow" card is present in both — a complete CTA inside the frame.
   */
  @Test
  void aStoryFirstRenderOpensOnTheFirstStoryBeatAndStillEndsOnTheClosingCard()
      throws IOException, InterruptedException {
    assumeTrue(ffmpegAvailable, "ffmpeg/ffprobe are not installed on this machine");

    // A bright story still and the real brand frames the executor generates.
    Path story = still("story.png", "0xE0A040");
    Path introCard = workDir.resolve("brand-intro.png");
    Path outroCard = workDir.resolve("brand-outro.png");
    Files.write(introCard, overlay.brandIntroPng(WIDTH, HEIGHT, "Midnight Mysteries", null));
    Files.write(outroCard, overlay.brandOutroPng(WIDTH, HEIGHT, "Midnight Mysteries"));
    Path narration = tone("story-narration.wav", SCENE_SECONDS);
    Path fontsDir = CaptionFonts.materialize(workDir.resolve("fonts"));
    FfmpegMediaRenderer renderer =
        new FfmpegMediaRenderer(
            new FfmpegMediaRenderer.Settings("ffmpeg", "ffprobe", Duration.ofMinutes(2)));

    MediaRenderer.RenderResult storyFirst =
        renderer.render(storyRequest(story, null, outroCard, narration, fontsDir, "story-first"));
    MediaRenderer.RenderResult withWelcomeFrame =
        renderer.render(
            storyRequest(story, introCard, outroCard, narration, fontsDir, "with-welcome-frame"));

    double storyFirstOpening = meanFrameLuma(storyFirst.outputFile(), BigDecimal.ZERO);
    double welcomeFrameOpening = meanFrameLuma(withWelcomeFrame.outputFile(), BigDecimal.ZERO);
    double storyLuma =
        meanFrameLuma(storyFirst.outputFile(), SCENE_SECONDS.subtract(new BigDecimal("0.2")));
    double closingLuma =
        meanFrameLuma(
            storyFirst.outputFile(), storyFirst.durationSeconds().subtract(new BigDecimal("0.3")));

    // Story-first: the very first frame already is the first story beat.
    assertThat(storyFirstOpening)
        .as("first frame of a story-first render is the first scene, not the brand card")
        .isCloseTo(storyLuma, org.assertj.core.data.Offset.offset(12.0));
    // Opt-in welcome frame: the first frame is a different picture from the story beat.
    assertThat(welcomeFrameOpening)
        .as("the welcome frame replaces the opening picture when the series asked for it")
        .isNotCloseTo(storyLuma, org.assertj.core.data.Offset.offset(12.0));
    // Either way the render ends on the closing card with the CTA inside the frame.
    assertThat(closingLuma).as("closing card is drawn, not a black frame").isGreaterThan(5.0);
    assertThat(
            meanFrameLuma(
                withWelcomeFrame.outputFile(),
                withWelcomeFrame.durationSeconds().subtract(new BigDecimal("0.3"))))
        .isCloseTo(closingLuma, org.assertj.core.data.Offset.offset(6.0));
    // The welcome frame is exactly what made the timelines differ in length.
    assertThat(withWelcomeFrame.durationSeconds().subtract(storyFirst.durationSeconds()))
        .isBetween(new BigDecimal("1.7"), new BigDecimal("2.3"));
  }

  /** One branded render: optional welcome frame, the story scene, and the closing card. */
  private static MediaRenderer.RenderRequest storyRequest(
      Path story, Path introCard, Path outroCard, Path narration, Path fontsDir, String name)
      throws IOException {
    List<MediaRenderer.SceneInput> scenes = new ArrayList<>();
    if (introCard != null) {
      scenes.add(
          new MediaRenderer.SceneInput(
              introCard,
              VisualType.IMAGE,
              new BigDecimal("2.000"),
              MotionEffect.NONE,
              TransitionKind.CUT,
              List.of(),
              false));
    }
    scenes.add(
        new MediaRenderer.SceneInput(
            story,
            VisualType.IMAGE,
            SCENE_SECONDS,
            MotionEffect.NONE,
            TransitionKind.CUT,
            List.of(),
            true));
    scenes.add(
        new MediaRenderer.SceneInput(
            outroCard,
            VisualType.IMAGE,
            new BigDecimal("2.000"),
            MotionEffect.NONE,
            TransitionKind.CUT,
            List.of(),
            false));
    Path dir = workDir.resolve(name);
    Files.createDirectories(dir);
    return new MediaRenderer.RenderRequest(
        dir,
        WIDTH,
        HEIGHT,
        FPS,
        RenderQuality.DRAFT,
        scenes,
        null,
        narration,
        null,
        dir.resolve("output.mp4"),
        dir.resolve("thumbnail.jpg"),
        null,
        fontsDir);
  }

  /** Two word-timed cues whose windows are already exclusive and ordered. */
  private static List<AssSubtitleWriter.TimedCue> cues() {
    return List.of(
        new AssSubtitleWriter.TimedCue(
            "The dragon tried to breathe",
            new BigDecimal("0.20"),
            new BigDecimal("1.60"),
            List.of(
                word("The", "0.20", "0.40"),
                word("dragon", "0.40", "0.80"),
                word("tried", "0.80", "1.20"),
                word("to", "1.20", "1.40"),
                word("breathe", "1.40", "1.60"))),
        new AssSubtitleWriter.TimedCue(
            "but nothing came out",
            new BigDecimal("3.20"),
            new BigDecimal("4.60"),
            List.of(
                word("but", "3.20", "3.40"),
                word("nothing", "3.40", "3.80"),
                word("came", "3.80", "4.20"),
                word("out", "4.20", "4.60"))));
  }

  private static Path still(String name, String colour) throws IOException, InterruptedException {
    Path target = workDir.resolve(name);
    run(
        List.of(
            "ffmpeg",
            "-y",
            "-nostdin",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "color=c=" + colour + ":s=" + WIDTH + "x" + HEIGHT,
            "-frames:v",
            "1",
            target.toString()));
    assertThat(Files.isRegularFile(target)).isTrue();
    return target;
  }

  private static Path tone(String name, BigDecimal seconds)
      throws IOException, InterruptedException {
    Path target = workDir.resolve(name);
    run(
        List.of(
            "ffmpeg",
            "-y",
            "-nostdin",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "sine=frequency=220:duration=" + seconds.toPlainString(),
            "-c:a",
            "pcm_s16le",
            target.toString()));
    assertThat(Files.isRegularFile(target)).isTrue();
    return target;
  }

  private static String ffprobe(Path video) throws IOException, InterruptedException {
    return run(
        List.of(
            "ffprobe",
            "-v",
            "error",
            "-show_entries",
            "stream=codec_name,pix_fmt,width,height",
            "-of",
            "default=noprint_wrappers=1",
            video.toString()));
  }

  /**
   * Mean luma (0-255) of one frame at {@code atSeconds}, measured by FFmpeg on a 16x16 grey copy.
   */
  private static double meanFrameLuma(Path video, BigDecimal atSeconds)
      throws IOException, InterruptedException {
    Process process =
        new ProcessBuilder(
                "ffmpeg",
                "-nostdin",
                "-hide_banner",
                "-loglevel",
                "error",
                "-ss",
                atSeconds.max(BigDecimal.ZERO).toPlainString(),
                "-i",
                video.toString(),
                "-frames:v",
                "1",
                "-vf",
                "scale=16:16,format=gray",
                "-f",
                "rawvideo",
                "-")
            .redirectErrorStream(false)
            .start();
    byte[] frame = process.getInputStream().readAllBytes();
    process.waitFor();
    long total = 0;
    for (byte value : frame) {
      total += value & 0xFF;
    }
    return frame.length == 0 ? 0.0 : (double) total / frame.length;
  }

  private static final Pattern DIALOGUE =
      Pattern.compile("^Dialogue: 0,(\\d+):(\\d+):(\\d+)\\.(\\d+),(\\d+):(\\d+):(\\d+)\\.(\\d+),");

  /** Start/end (seconds) of every caption dialogue event in the written ASS file, in file order. */
  private static List<BigDecimal[]> dialogueWindows(String ass) {
    List<BigDecimal[]> windows = new ArrayList<>();
    for (String line : ass.split("\\R")) {
      if (!line.startsWith("Dialogue: 0,") || line.contains(",Title,")) {
        continue;
      }
      Matcher matcher = DIALOGUE.matcher(line);
      if (!matcher.find()) {
        continue;
      }
      windows.add(
          new BigDecimal[] {
            assSeconds(matcher.group(1), matcher.group(2), matcher.group(3), matcher.group(4)),
            assSeconds(matcher.group(5), matcher.group(6), matcher.group(7), matcher.group(8))
          });
    }
    return windows;
  }

  private static BigDecimal assSeconds(
      String hours, String minutes, String seconds, String centis) {
    return new BigDecimal(hours)
        .multiply(BigDecimal.valueOf(3600))
        .add(new BigDecimal(minutes).multiply(BigDecimal.valueOf(60)))
        .add(new BigDecimal(seconds))
        .add(new BigDecimal(centis).movePointLeft(2));
  }

  private static String run(List<String> command) throws IOException, InterruptedException {
    Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    int exit = process.waitFor();
    assertThat(exit).as("command %s failed: %s", command, output).isZero();
    return output;
  }

  private static boolean binaryExists(String binary) {
    try {
      Process process = new ProcessBuilder(binary, "-version").redirectErrorStream(true).start();
      process.getInputStream().readAllBytes();
      return process.waitFor() == 0;
    } catch (IOException | InterruptedException exception) {
      return false;
    }
  }
}
