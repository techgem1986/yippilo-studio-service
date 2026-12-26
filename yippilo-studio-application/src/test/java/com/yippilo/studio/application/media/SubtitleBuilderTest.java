package com.yippilo.studio.application.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.TranscriptionSegment;
import java.util.List;
import org.junit.jupiter.api.Test;

class SubtitleBuilderTest {

  @Test
  void buildsTimedSrtCuesFromNarrationText() {
    List<SubtitleBuilder.Cue> cues =
        SubtitleBuilder.fromText(
            "Most buyers compare the sticker price. The real cost hides in the extras! "
                + "Check these three signals before you commit?");

    assertThat(cues).hasSize(3);
    assertThat(cues.get(0).index()).isEqualTo(1);
    assertThat(cues.get(0).startMs()).isZero();
    assertThat(cues.get(0).endMs()).isGreaterThanOrEqualTo(1200);
    assertThat(cues.get(1).startMs()).isEqualTo(cues.get(0).endMs());
    assertThat(cues.get(2).text()).startsWith("Check these three signals");

    String srt = SubtitleBuilder.toSrt(cues);
    assertThat(srt)
        .startsWith("1\n00:00:00,000 --> ")
        .contains("Most buyers compare the sticker price.")
        .contains("\n\n2\n");

    String vtt = SubtitleBuilder.toVtt(cues);
    assertThat(vtt).startsWith("WEBVTT\n\n1\n00:00:00.000 --> ");
  }

  @Test
  void splitsLongSentencesAndPrefersProviderSegments() {
    String longSentence = "word ".repeat(40).strip() + ".";
    List<SubtitleBuilder.Cue> chunked = SubtitleBuilder.fromText(longSentence);
    assertThat(chunked).hasSizeGreaterThan(1);
    assertThat(chunked).allSatisfy(cue -> assertThat(cue.text().length()).isLessThanOrEqualTo(84));

    List<SubtitleBuilder.Cue> fromSegments =
        SubtitleBuilder.fromTranscription(
            List.of(
                new TranscriptionSegment(0, 1500, "Hello from audio"),
                new TranscriptionSegment(1600, 3000, "Second line")),
            "ignored transcript");
    assertThat(fromSegments).hasSize(2);
    assertThat(fromSegments.get(0).text()).isEqualTo("Hello from audio");
    assertThat(fromSegments.get(1).startMs()).isEqualTo(1600);

    List<SubtitleBuilder.Cue> fallback =
        SubtitleBuilder.fromTranscription(List.of(), "Transcript without segments.");
    assertThat(fallback).hasSize(1);
    assertThat(fallback.get(0).text()).isEqualTo("Transcript without segments.");
  }
}
