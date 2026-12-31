package com.yippilo.studio.domain.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.domain.content.AspectRatio;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VideoProjectTest {

  private static final Instant NOW = Instant.parse("2026-12-26T10:00:00Z");

  private VideoProject project() {
    return new VideoProject(
        UUID.randomUUID(),
        UUID.randomUUID(),
        null,
        null,
        "Launch video",
        VideoProductionStatus.DRAFT,
        AspectRatio.PORTRAIT,
        VideoResolution.P1080,
        30,
        1,
        null,
        null,
        SubtitleStyle.CAPTION_BLOCK,
        "",
        false,
        UUID.randomUUID(),
        NOW,
        NOW);
  }

  private VideoRender queuedRender() {
    return new VideoRender(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        1,
        RenderStatus.QUEUED,
        1,
        RenderQuality.STANDARD,
        AspectRatio.PORTRAIT,
        VideoResolution.P720,
        24,
        VideoRender.RENDERER_FFMPEG,
        UUID.randomUUID(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        UUID.randomUUID(),
        NOW);
  }

  @Test
  void validatesProjectAndSceneInvariants() {
    assertThatThrownBy(() ->
            new VideoProject(
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                null,
                " ",
                VideoProductionStatus.DRAFT,
                AspectRatio.PORTRAIT,
                VideoResolution.P720,
                24,
                1,
                null,
                null,
                SubtitleStyle.CAPTION_BLOCK,
                "",
                false,
                null,
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("title");
    assertThatThrownBy(() ->
            new VideoScene(
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                VisualType.IMAGE,
                null,
                new BigDecimal("0.1"),
                MotionEffect.NONE,
                TransitionKind.CUT,
                "",
                "",
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("durationSeconds");
    VideoScene scene =
        new VideoScene(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            VisualType.VIDEO,
            null,
            new BigDecimal("2"),
            MotionEffect.PAN_LEFT,
            TransitionKind.FADE,
            "narration",
            "subtitle",
            NOW,
            NOW);
    assertThat(scene.durationSeconds()).isEqualByComparingTo("2.00");
    assertThat(scene.withSceneNumber(3, NOW).sceneNumber()).isEqualTo(3);
  }

  @Test
  void renderLifecycleNeverOverwritesASuccessfulOutput() {
    VideoRender queued = queuedRender();
    VideoRender running = queued.running(NOW.plusSeconds(1));
    assertThat(running.status()).isEqualTo(RenderStatus.RUNNING);
    assertThat(running.startedAt()).isEqualTo(NOW.plusSeconds(1));
    VideoRender succeeded =
        running.succeeded(
            "users/ws/videos/p/renders/r/output.mp4",
            "users/ws/videos/p/renders/r/thumbnail.jpg",
            "video/mp4",
            2048,
            new BigDecimal("4.5"),
            NOW.plusSeconds(10));
    assertThat(succeeded.status()).isEqualTo(RenderStatus.SUCCEEDED);
    assertThat(succeeded.outputSizeBytes()).isEqualTo(2048);
    assertThat(succeeded.durationSeconds()).isEqualByComparingTo("4.5");
    assertThatThrownBy(() -> succeeded.failed("boom", NOW.plusSeconds(20)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("successful render");
    assertThatThrownBy(() ->
            succeeded.succeeded("other/key.mp4", null, "video/mp4", 10, new BigDecimal("1"), NOW))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("succeed once");

    VideoRender failed = running.failed("FFMPEG_FAILED: boom", NOW.plusSeconds(5));
    assertThat(failed.status()).isEqualTo(RenderStatus.FAILED);
    assertThat(failed.failedReason()).isEqualTo("FFMPEG_FAILED: boom");
    assertThatThrownBy(() ->
            failed.succeeded(
                "key.mp4", null, "video/mp4", 10, new BigDecimal("1"), NOW.plusSeconds(6)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void resolutionDimensionsFollowTheAspectRatio() {
    assertThat(VideoResolution.P720.width(AspectRatio.PORTRAIT)).isEqualTo(720);
    assertThat(VideoResolution.P720.height(AspectRatio.PORTRAIT)).isEqualTo(1280);
    assertThat(VideoResolution.P720.width(AspectRatio.LANDSCAPE)).isEqualTo(1280);
    assertThat(VideoResolution.P720.height(AspectRatio.LANDSCAPE)).isEqualTo(720);
    assertThat(VideoResolution.P1080.width(AspectRatio.LANDSCAPE)).isEqualTo(1920);
    assertThat(VideoResolution.P1080.height(AspectRatio.LANDSCAPE)).isEqualTo(1080);
    assertThat(VideoResolution.P1080.width(AspectRatio.SQUARE)).isEqualTo(1080);
    assertThat(VideoResolution.P1080.height(AspectRatio.SQUARE)).isEqualTo(1080);
    assertThat(VideoResolution.parse("720p")).isEqualTo(VideoResolution.P720);
    assertThatThrownBy(() -> VideoResolution.parse("4k"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(project().manifestRevision()).isEqualTo(1);
  }

  @Test
  void keepsTheCaptionStyleOnCopiesAndRejectsUnknownStyles() {
    VideoProject project =
        new VideoProject(
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            null,
            "Karaoke captions",
            VideoProductionStatus.DRAFT,
            AspectRatio.PORTRAIT,
            VideoResolution.P1080,
            30,
            1,
            null,
            null,
            SubtitleStyle.WORD_BY_WORD,
            " Karaoke ",
            false,
            UUID.randomUUID(),
            NOW,
            NOW);

    assertThat(project.captionStyle()).isEqualTo("karaoke");
    assertThat(project.withRevision(2, NOW).captionStyle()).isEqualTo("karaoke");
    assertThat(project.withStatus(VideoProductionStatus.RENDERING, NOW).captionStyle())
        .isEqualTo("karaoke");

    assertThatThrownBy(() ->
            new VideoProject(
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                null,
                "Bad style",
                VideoProductionStatus.DRAFT,
                AspectRatio.PORTRAIT,
                VideoResolution.P1080,
                30,
                1,
                null,
                null,
                SubtitleStyle.CAPTION_BLOCK,
                "neon-unicorn",
                false,
                null,
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("captionStyle");
  }
}
