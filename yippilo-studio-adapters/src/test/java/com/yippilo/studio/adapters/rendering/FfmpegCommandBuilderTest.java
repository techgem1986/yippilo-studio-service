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
    return new MediaRenderer.SceneInput(
        DIR.resolve(file),
        VisualType.IMAGE,
        new BigDecimal(duration),
        motion,
        transition,
        subtitle == null ? null : DIR.resolve(subtitle));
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
    assertThat(args).contains("-c:a", "aac");
    assertThat(args).contains(DIR.resolve("out.mp4").toString());
    String filter = args.get(args.indexOf("-filter_complex") + 1);
    assertThat(filter)
        .contains("zoompan=z='min(zoom+0.0008,1.15)'")
        .contains("overlay=0:0:format=auto:shortest=0")
        .contains("xfade=transition=fade:duration=0.5:offset=1.5")
        .doesNotContain("concat=n=2")
        .contains("amix=inputs=2:duration=longest:normalize=0")
        .contains("scale=720:1280");
    // User content is never embedded in the filter graph: only labels and server numbers.
    assertThat(filter).doesNotContain("scene-1.png").doesNotContain("subtitle");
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
    assertThat(filter).contains("apad=whole_dur=3").contains("[narr]anull[aout]");
    assertThat(args).contains("-map", "[aout]");
  }
}
