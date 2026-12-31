package com.yippilo.studio.application.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.WordTiming;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NarrationTimingsTest {

  @Test
  void writeStoresTimingsAndClearsAPreviousIssue() {
    Map<String, Object> metadata = new LinkedHashMap<>();
    NarrationTimings.recordIssue(metadata, "transcription model x returned no word timestamps");
    assertThat(NarrationTimings.issue(metadata)).contains("no word timestamps");
    assertThat(NarrationTimings.read(metadata)).isEmpty();

    NarrationTimings.write(
        metadata,
        new ForcedAligner.Alignment(
            List.of(new WordTiming("hello", 0, 400), new WordTiming("world", 400, 900)), 1.0),
        "hello world");

    assertThat(NarrationTimings.issue(metadata)).isNull();
    assertThat(NarrationTimings.read(metadata)).hasSize(2);
    assertThat(NarrationTimings.read(metadata).get(1).startMs()).isEqualTo(400);
    assertThat(NarrationTimings.alignedText(metadata)).isEqualTo("hello world");
  }

  @Test
  void recordIssueDropsTimingsLeftFromAnEarlierAttempt() {
    Map<String, Object> metadata = new LinkedHashMap<>();
    NarrationTimings.write(
        metadata,
        new ForcedAligner.Alignment(List.of(new WordTiming("hello", 0, 400)), 1.0),
        "hello");

    NarrationTimings.recordIssue(metadata, "transcription failed: TIMEOUT");

    assertThat(NarrationTimings.read(metadata)).isEmpty();
    assertThat(NarrationTimings.issue(metadata)).isEqualTo("transcription failed: TIMEOUT");
  }
}
