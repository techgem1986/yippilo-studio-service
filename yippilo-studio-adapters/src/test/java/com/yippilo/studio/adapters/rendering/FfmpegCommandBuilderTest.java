package com.yippilo.studio.adapters.rendering;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.domain.video.MotionEffect;
import com.yippilo.studio.domain.video.RenderQuality;
import com.yippilo.studio.domain.video.TransitionKind;
import com.yippilo.studio.domain.video.VisualType;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class FfmpegCommandBuilderTest {

  private static final Path DIR = Path.of("/tmp/render-plan");

  private MediaRenderer.SceneInput image(
      String file,
      String duration,
      MotionEffect motion,
      TransitionKind transition,
      String subtitle) {
    List<MediaRenderer.SubtitleCue> cues =
        subtitle == null
            ? List.of()
            : List.of(
                new MediaRenderer.SubtitleCue(
                    DIR.resolve(subtitle), BigDecimal.ZERO, new BigDecimal(duration)));
    return new MediaRenderer.SceneInput(
        DIR.resolve(file), VisualType.IMAGE, new BigDecimal(duration), motion, transition, cues);
  }

  @Test
  void buildsMixedScenePlanWithMotionSubtitleTransitionsAndAudioMixing() {
    MediaRenderer.SceneInput scene1 =
        image("scene-1.png", "2", MotionEffect.SLOW_ZOOM_IN, TransitionKind.FADE, "sub-1.png");
    MediaRenderer.SceneInput scene2 =
        new MediaRenderer.SceneInput(
            DIR.resolve("scene-2.mp4"),
            VisualType.VIDEO,
            new BigDecimal("3"),
            MotionEffect.NONE,
            TransitionKind.CUT,
            null);
    MediaRenderer.RenderRequest request =
        new MediaRenderer.RenderRequest(
            DIR,
            720,
            1280,
            24,
            RenderQuality.DRAFT,
            List.of(scene1, scene2),
            DIR.resolve("music.mp3"),
            DIR.resolve("narration.wav"),
            DIR.resolve("watermark.png"),
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"));

    FfmpegCommandBuilder.Plan plan = FfmpegCommandBuilder.videoPlan(request);
    List<String> args = plan.arguments();

    // 2s + 3s - 0.5s fade overlap = 4.5s
    assertThat(plan.expectedDurationSeconds()).isEqualByComparingTo("4.5");
    assertThat(args).contains("-filter_complex", "-c:v", "libx264", "-preset", "ultrafast");
    assertThat(args).contains("-map", "[vfinal]", "-map", "[aout]");
    assertThat(args).contains("-c:a", "aac", "-ac", "2");
    assertThat(args).contains("-color_range", "tv", "-colorspace", "bt709");
    // Caption decoders and the encoder are single-threaded: bounded frame buffers keep a render
    // inside a small container's memory limit.
    assertThat(args).contains("-threads", "1");
    assertThat(args).contains(DIR.resolve("out.mp4").toString());
    String filter = args.get(args.indexOf("-filter_complex") + 1);
    assertThat(filter)
        .contains("scale=720*2:1280*2:flags=lanczos")
        .contains("zoompan=z='min(zoom+0.003750,1.18)'")
        .contains(
            "format=rgba,tpad=stop_mode=clone:stop_duration=2,fps=24,trim=duration=2,"
                + "setpts=PTS-STARTPTS[cap0_0]")
        .contains("null[caps0]")
        .contains("overlay=0:819:format=auto:shortest=0[s0]")
        .contains("xfade=transition=fade:duration=0.5:offset=1.5")
        .doesNotContain("concat=n=2")
        .contains("amix=inputs=2:duration=longest:normalize=0")
        .contains("sidechaincompress=threshold=0.03:ratio=8:attack=20:release=1000")
        .contains("loudnorm=I=-14:TP=-1.5:LRA=7")
        .contains("gblur=sigma=24")
        .contains("out_color_matrix=bt709:out_range=tv")
        .contains("scale=720:1280");
    // User content is never embedded in the filter graph: only labels and server numbers.
    assertThat(filter).doesNotContain("scene-1.png").doesNotContain("subtitle");
  }

  @Test
  void keepsTheFilterGraphWellFormedForASquareStillwithMotionOverABlurredBackdrop() {
    MediaRenderer.SceneInput square =
        new MediaRenderer.SceneInput(
            DIR.resolve("scene-1.png"),
            VisualType.IMAGE,
            new BigDecimal("3"),
            MotionEffect.SLOW_ZOOM_IN,
            TransitionKind.CUT,
            List.of(),
            false); // a square still on a 9:16 frame: blurred backdrop, no cover crop
    MediaRenderer.RenderRequest request =
        new MediaRenderer.RenderRequest(
            DIR,
            1080,
            1920,
            30,
            RenderQuality.STANDARD,
            List.of(square),
            null,
            null,
            null,
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"));

    List<String> args = FfmpegCommandBuilder.videoPlan(request).arguments();
    String filter = args.get(args.indexOf("-filter_complex") + 1);

    // A label immediately followed by a comma ("[comp0],scale=…") makes FFmpeg read an empty
    // filter name and abort the render with "No such filter: ''" (exit 8).
    assertThat(filter).doesNotContain("],").doesNotContain(",,").doesNotContain((";,"));
    assertThat(filter).contains("[comp0]scale=1080*2:1920*2:flags=lanczos,zoompan=");
    assertThat(filter).contains("gblur=sigma=24");
  }

  @Test
  void delaysTheNarrationByTheBrandedWelcomeFrameInBothAudioPasses() {
    MediaRenderer.SceneInput intro =
        new MediaRenderer.SceneInput(
            DIR.resolve("brand-intro.png"),
            VisualType.IMAGE,
            new BigDecimal("2"),
            MotionEffect.NONE,
            TransitionKind.CUT,
            List.of(),
            true);
    MediaRenderer.SceneInput scene =
        new MediaRenderer.SceneInput(
            DIR.resolve("scene-1.png"),
            VisualType.IMAGE,
            new BigDecimal("4"),
            MotionEffect.NONE,
            TransitionKind.CUT,
            List.of(),
            true);
    MediaRenderer.RenderRequest request =
        new MediaRenderer.RenderRequest(
            DIR,
            1080,
            1920,
            30,
            RenderQuality.STANDARD,
            List.of(intro, scene),
            DIR.resolve("music.mp3"),
            DIR.resolve("narration.wav"),
            null,
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"),
            null,
            null,
            new BigDecimal("2.0"));

    List<String> args = FfmpegCommandBuilder.videoPlan(request).arguments();
    String filter = args.get(args.indexOf("-filter_complex") + 1);
    // The narration starts after the 2 s welcome frame; the music bed is not delayed.
    assertThat(filter).contains("adelay=2000:all=1");
    assertThat(filter).contains("atrim=duration=6");
    // The loudness measurement pass mixes the same delayed narration, so the two agree.
    List<String> measure = FfmpegCommandBuilder.audioLoudnessPlan(request).arguments();
    assertThat(measure.get(measure.indexOf("-filter_complex") + 1)).contains("adelay=2000:all=1");
  }

  @Test
  void concatenatesSceneCuesIntoSingleCaptionStreamInsteadOfOverlayingEachCue() {
    MediaRenderer.SubtitleCue first =
        new MediaRenderer.SubtitleCue(
            DIR.resolve("c1.png"), BigDecimal.ZERO, new BigDecimal("1.5"));
    MediaRenderer.SubtitleCue second =
        new MediaRenderer.SubtitleCue(
            DIR.resolve("c2.png"), new BigDecimal("1.5"), new BigDecimal("4"));
    MediaRenderer.SceneInput scene =
        new MediaRenderer.SceneInput(
            DIR.resolve("scene-1.png"),
            VisualType.IMAGE,
            new BigDecimal("4"),
            MotionEffect.NONE,
            TransitionKind.CUT,
            List.of(first, second));
    MediaRenderer.RenderRequest request =
        new MediaRenderer.RenderRequest(
            DIR,
            1080,
            1920,
            30,
            RenderQuality.STANDARD,
            List.of(scene),
            null,
            null,
            null,
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"));

    List<String> args = FfmpegCommandBuilder.videoPlan(request).arguments();
    String filter = args.get(args.indexOf("-filter_complex") + 1);

    // One caption stream per scene: the two stills are concatenated (each stretched to its own
    // duration from a single decoded frame) instead of being overlaid one by one.
    assertThat(filter)
        .contains("concat=n=2:v=1:a=0[caps0]")
        .contains("overlay=0:1228:format=auto:shortest=0[s0]")
        .contains("tpad=stop_mode=clone:stop_duration=1.5,fps=30,trim=duration=1.5")
        .contains("tpad=stop_mode=clone:stop_duration=2.5,fps=30,trim=duration=2.5")
        .doesNotContain("enable=");
    assertThat(args).doesNotContain("enable");
    // Each caption still is decoded once and duplicated by reference, not looped at frame rate.
    assertThat(args).containsSubsequence("-threads", "1", "-i", DIR.resolve("c1.png").toString());
    assertThat(args).doesNotContain("-loop");
  }

  @Test
  void normalisesLoudnessLinearlyWhenAMeasurementIsAvailable() {
    MediaRenderer.SceneInput scene =
        image("scene-1.png", "4", MotionEffect.NONE, TransitionKind.CUT, null);
    MediaRenderer.RenderRequest request =
        new MediaRenderer.RenderRequest(
            DIR,
            1080,
            1920,
            30,
            RenderQuality.STANDARD,
            List.of(scene),
            DIR.resolve("music.mp3"),
            DIR.resolve("narration.mp3"),
            null,
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"));

    FfmpegCommandBuilder.Plan measurement = FfmpegCommandBuilder.audioLoudnessPlan(request);
    assertThat(measurement).isNotNull();
    assertThat(measurement.arguments()).contains("[ameas]", "-f", "null", "-");
    assertThat(measurement.arguments().get(measurement.arguments().indexOf("-filter_complex") + 1))
        .contains("loudnorm=I=-14:TP=-1.5:LRA=7:print_format=json")
        .contains("sidechaincompress");

    FfmpegCommandBuilder.Plan normalised =
        FfmpegCommandBuilder.videoPlan(
            request,
            new FfmpegCommandBuilder.LoudnessMeasurement(
                new BigDecimal("-20.35"),
                new BigDecimal("-3.90"),
                new BigDecimal("2.40"),
                new BigDecimal("-30.35"),
                new BigDecimal("0.18")));
    String filter =
        normalised.arguments().get(normalised.arguments().indexOf("-filter_complex") + 1);
    assertThat(filter)
        .contains(
            "loudnorm=I=-14:TP=-1.5:LRA=7:measured_I=-20.35:measured_TP=-3.9:measured_LRA=2.4"
                + ":measured_thresh=-30.35:offset=0.18:linear=true")
        .contains("aresample=44100,atrim=duration=4");

    // Without audio there is nothing to measure.
    MediaRenderer.RenderRequest silent =
        new MediaRenderer.RenderRequest(
            DIR,
            1080,
            1920,
            30,
            RenderQuality.STANDARD,
            List.of(scene),
            null,
            null,
            null,
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"));
    assertThat(FfmpegCommandBuilder.audioLoudnessPlan(silent)).isNull();
  }

  @Test
  void drawsCaptionsFromOneAssFileWithLibassAndBundledFonts() {
    MediaRenderer.SceneInput scene =
        image("scene-1.png", "4", MotionEffect.NONE, TransitionKind.CUT, null);
    MediaRenderer.RenderRequest request =
        new MediaRenderer.RenderRequest(
            DIR,
            1080,
            1920,
            30,
            RenderQuality.STANDARD,
            List.of(scene),
            null,
            null,
            null,
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"),
            DIR.resolve("captions.ass"),
            DIR.resolve("fonts"));

    FfmpegCommandBuilder.Plan plan = FfmpegCommandBuilder.videoPlan(request);
    String filter = plan.arguments().get(plan.arguments().indexOf("-filter_complex") + 1);

    assertThat(filter)
        .contains("ass=filename='")
        .contains("captions.ass'")
        .contains(":fontsdir='")
        .contains("fonts'")
        .contains("[vsubs]");
    assertThat(plan.arguments()).contains("-map", "[vsubs]");
  }

  @Test
  void usesConcatForCutTransitionsAndAnWhenNoAudioTracks() {
    MediaRenderer.SceneInput scene1 =
        image("scene-1.png", "2", MotionEffect.NONE, TransitionKind.WIPE, null);
    MediaRenderer.SceneInput scene2 =
        image("scene-2.png", "4", MotionEffect.PAN_LEFT, TransitionKind.CUT, null);
    MediaRenderer.RenderRequest request =
        new MediaRenderer.RenderRequest(
            DIR,
            1280,
            720,
            30,
            RenderQuality.HIGH,
            List.of(scene1, scene2),
            null,
            null,
            null,
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"));
    FfmpegCommandBuilder.Plan plan = FfmpegCommandBuilder.videoPlan(request);
    List<String> args = plan.arguments();
    String filter = args.get(args.indexOf("-filter_complex") + 1);
    assertThat(plan.expectedDurationSeconds()).isEqualByComparingTo("5.5");
    assertThat(filter)
        .contains("xfade=transition=wipeleft:duration=0.5:offset=1.5")
        .contains("zoompan=z='1.10'");
    assertThat(args).contains("-an");
    assertThat(args).doesNotContain("-c:a");
    assertThat(args).contains("-preset", "medium");
    assertThat(args).doesNotContain("[aout]");

    // CUT transitions concat the normalized scenes without crossfade.
    MediaRenderer.RenderRequest cutOnly =
        new MediaRenderer.RenderRequest(
            DIR,
            1280,
            720,
            30,
            RenderQuality.DRAFT,
            List.of(
                image("scene-1.png", "2", MotionEffect.NONE, TransitionKind.CUT, null),
                image("scene-2.png", "3", MotionEffect.NONE, TransitionKind.CUT, null)),
            null,
            null,
            null,
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"));
    FfmpegCommandBuilder.Plan cutPlan = FfmpegCommandBuilder.videoPlan(cutOnly);
    String cutFilter = cutPlan.arguments().get(cutPlan.arguments().indexOf("-filter_complex") + 1);
    assertThat(cutPlan.expectedDurationSeconds()).isEqualByComparingTo("5.0");
    assertThat(cutFilter).contains("concat=n=2:v=1:a=0").doesNotContain("xfade=");
  }

  @Test
  void thumbnailAndAudioOverlayArgumentsAreBoundedAndComplete() {
    List<String> thumbnail =
        FfmpegCommandBuilder.thumbnailArguments(
            DIR.resolve("out.mp4"), DIR.resolve("thumb.jpg"), 720, 1280, new BigDecimal("4.5"));
    assertThat(thumbnail).contains("-ss", "0.5", "-frames:v", "1", "scale=360:-2");
    assertThat(thumbnail.get(thumbnail.size() - 1)).isEqualTo(DIR.resolve("thumb.jpg").toString());

    // Single narration-only render uses anull pass-through and pads to the timeline duration.
    MediaRenderer.SceneInput scene =
        image("scene-1.png", "3", MotionEffect.NONE, TransitionKind.CUT, null);
    MediaRenderer.RenderRequest narrationOnly =
        new MediaRenderer.RenderRequest(
            DIR,
            720,
            720,
            24,
            RenderQuality.STANDARD,
            List.of(scene),
            null,
            DIR.resolve("narration.wav"),
            null,
            DIR.resolve("out.mp4"),
            DIR.resolve("thumb.jpg"));
    List<String> args = FfmpegCommandBuilder.videoPlan(narrationOnly).arguments();
    String filter = args.get(args.indexOf("-filter_complex") + 1);
    assertThat(filter)
        .contains("apad=whole_dur=3")
        .contains("[premix]loudnorm=I=-14:TP=-1.5:LRA=7")
        .contains(",atrim=duration=3")
        .doesNotContain("sidechaincompress");
    assertThat(args).contains("-map", "[aout]");
  }
}
