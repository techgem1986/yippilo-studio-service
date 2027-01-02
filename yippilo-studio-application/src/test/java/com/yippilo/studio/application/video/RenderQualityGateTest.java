package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.video.RenderQuality;
import com.yippilo.studio.domain.video.RenderStatus;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoResolution;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The publication gate reads the report stored on a render and decides whether it may be published:
 * absent, stale, mismatched, incomplete and failed reports all hold in {@code BLOCK} mode and are
 * only observed in {@code REPORT_ONLY} mode (REQ-VQ-09, P4.2).
 */
class RenderQualityGateTest {

  @Test
  void observesRuntimeModeChangesWithoutRecreatingTheGate() {
    var mode = new java.util.concurrent.atomic.AtomicReference<>(RenderQualityGate.Mode.BLOCK);
    var gate = new RenderQualityGate(mode::get);
    assertThat(gate.check(renderWith(null)).allowed()).isFalse();
    mode.set(RenderQualityGate.Mode.REPORT_ONLY);
    assertThat(gate.check(renderWith(null)).allowed()).isTrue();
    assertThat(gate.check(renderWith(null)).holding()).isTrue();
  }

  private static final UUID RENDER_ID = new UUID(0, 9);

  private static Map<String, Object> passingReport(String renderId) {
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("publishable", true);
    report.put("checkVersion", RenderQualityCheck.CHECK_VERSION);
    report.put("status", "PASS");
    report.put("checks", List.copyOf(RenderQualityGate.REQUIRED_CHECKS));
    report.put("findings", List.of());
    report.put("renderId", renderId);
    return report;
  }

  private static VideoRender renderWith(Map<String, Object> report) {
    VideoRender render =
        new VideoRender(
            RENDER_ID,
            new UUID(0, 1),
            new UUID(0, 2),
            1,
            RenderStatus.SUCCEEDED,
            1,
            RenderQuality.STANDARD,
            AspectRatio.PORTRAIT,
            VideoResolution.P1080,
            30,
            VideoRender.RENDERER_FFMPEG,
            new UUID(0, 3),
            null,
            "users/u/videos/p/renders/r/output.mp4",
            "users/u/videos/p/renders/r/thumbnail.jpg",
            "video/mp4",
            1024L,
            new BigDecimal("12.5"),
            null,
            Instant.parse("2027-01-01T09:00:00Z"),
            Instant.parse("2027-01-01T09:01:00Z"),
            new UUID(0, 2),
            Instant.parse("2027-01-01T09:00:00Z"));
    return report == null ? render : render.withQualityReport(report);
  }

  @Test
  void allowsARenderWhoseStoredReportPassed() {
    RenderQualityGate.Decision decision =
        RenderQualityGate.blocking().check(renderWith(passingReport(RENDER_ID.toString())));

    assertThat(decision.allowed()).isTrue();
    assertThat(decision.holding()).isFalse();
    assertThat(decision.code()).isEqualTo("RENDER_QUALITY_OK");
  }

  @Test
  void holdsARenderWithoutAReportAndOnlyObservesItInReportOnlyMode() {
    VideoRender render = renderWith(null);

    RenderQualityGate.Decision blocking = RenderQualityGate.blocking().check(render);
    assertThat(blocking.allowed()).isFalse();
    assertThat(blocking.code()).isEqualTo("RENDER_QUALITY_REPORT_MISSING");

    RenderQualityGate.Decision observing = RenderQualityGate.reportOnly().check(render);
    assertThat(observing.allowed()).isTrue();
    assertThat(observing.holding()).isTrue();
    assertThat(observing.code()).isEqualTo("RENDER_QUALITY_REPORT_MISSING");
  }

  @Test
  void holdsAReportWrittenByAnOlderCheckVersion() {
    Map<String, Object> report = passingReport(RENDER_ID.toString());
    report.put("checkVersion", "1");

    RenderQualityGate.Decision decision = RenderQualityGate.blocking().check(renderWith(report));

    assertThat(decision.allowed()).isFalse();
    assertThat(decision.code()).isEqualTo("RENDER_QUALITY_REPORT_STALE");
    assertThat(decision.detail()).contains("re-render");
  }

  @Test
  void holdsAReportThatBelongsToADifferentRender() {
    RenderQualityGate.Decision decision =
        RenderQualityGate.blocking().check(renderWith(passingReport(UUID.randomUUID().toString())));

    assertThat(decision.allowed()).isFalse();
    assertThat(decision.code()).isEqualTo("RENDER_QUALITY_REPORT_MISMATCH");
  }

  @Test
  void holdsAReportThatDidNotRunEveryRequiredCheck() {
    Map<String, Object> report = passingReport(RENDER_ID.toString());
    report.put(
        "checks",
        List.of(RenderQualityCheck.CHECK_TIMELINE, RenderQualityCheck.CHECK_CAPTION_TEXT));

    RenderQualityGate.Decision decision = RenderQualityGate.blocking().check(renderWith(report));

    assertThat(decision.allowed()).isFalse();
    assertThat(decision.code()).isEqualTo("RENDER_QUALITY_INCOMPLETE");
    assertThat(decision.detail())
        .contains(RenderQualityCheck.CHECK_CAPTION_WINDOWS)
        .contains(RenderQualityCheck.CHECK_RENDER_OUTPUT);
  }

  @Test
  void holdsARenderWhoseReportCarriesABlockingFinding() {
    Map<String, Object> report = passingReport(RENDER_ID.toString());
    report.put("publishable", false);
    report.put(
        "findings",
        List.of(
            Map.of(
                "code",
                "CAPTION_OVERLAP",
                "status",
                "FAIL",
                "blocking",
                true,
                "detail",
                "2 caption cue(s) start while the previous cue is still on screen")));

    RenderQualityGate.Decision decision = RenderQualityGate.blocking().check(renderWith(report));

    assertThat(decision.allowed()).isFalse();
    assertThat(decision.code()).isEqualTo("RENDER_QUALITY_BLOCKED");
    assertThat(decision.detail()).contains("CAPTION_OVERLAP");
  }

  @Test
  void treatsAMissingRenderAsAnUnknownOutcome() {
    RenderQualityGate.Decision decision = RenderQualityGate.blocking().check((VideoRender) null);
    assertThat(decision.allowed()).isFalse();
    assertThat(decision.code()).isEqualTo("RENDER_QUALITY_REPORT_MISSING");
  }
}
