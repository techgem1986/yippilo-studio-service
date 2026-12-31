package com.yippilo.studio.application.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.WordTiming;
import java.util.List;
import org.junit.jupiter.api.Test;

class ForcedAlignerTest {

  @Test
  void keepsTheScriptWordsAndBorrowsOnlyTheTranscriptTimes() {
    String script = "King Midas asked the god for one wish.";
    List<WordTiming> transcript =
        List.of(
            new WordTiming("king", 200, 500),
            new WordTiming("my-das", 520, 900),
            new WordTiming("asked", 950, 1200),
            new WordTiming("the", 1220, 1300),
            new WordTiming("god", 1350, 1600),
            new WordTiming("for", 1620, 1700),
            new WordTiming("one", 1750, 1900),
            new WordTiming("wish", 1950, 2300));

    ForcedAligner.Alignment alignment = ForcedAligner.align(script, transcript);

    assertThat(alignment.reliable()).isTrue();
    assertThat(alignment.words()).hasSize(8);
    // "Midas" is spelled as the script writes it, not as the transcript heard it.
    assertThat(alignment.words().get(1).word()).isEqualTo("Midas");
    assertThat(alignment.words().get(1).startMs()).isEqualTo(520);
    assertThat(alignment.words().get(0).startMs()).isEqualTo(200);
    assertThat(alignment.words().get(7).endMs()).isEqualTo(2300);
  }

  @Test
  void interpolatesWordsTheTranscriptMissedBetweenTheMatchedAnchors() {
    String script = "The Forgotten Curse of King Midas struck at dawn.";
    List<WordTiming> transcript =
        List.of(
            new WordTiming("the", 100, 200),
            new WordTiming("curse", 300, 500),
            new WordTiming("of", 520, 560),
            new WordTiming("king", 600, 760),
            new WordTiming("midas", 780, 1100),
            new WordTiming("struck", 1150, 1350),
            new WordTiming("at", 1360, 1400),
            new WordTiming("dawn", 1450, 1700));

    ForcedAligner.Alignment alignment = ForcedAligner.align(script, transcript);

    assertThat(alignment.words()).hasSize(9);
    assertThat(alignment.words().get(0).word()).isEqualTo("The");
    WordTiming interpolated = alignment.words().get(1);
    assertThat(interpolated.word()).isEqualTo("Forgotten");
    assertThat(interpolated.startMs()).isBetween(200, 300);
    assertThat(interpolated.endMs()).isLessThanOrEqualTo(300);
    // Windows stay ordered and never overlap.
    for (int index = 1; index < alignment.words().size(); index++) {
      assertThat(alignment.words().get(index).startMs())
          .isGreaterThanOrEqualTo(alignment.words().get(index - 1).startMs());
      assertThat(alignment.words().get(index).endMs())
          .isGreaterThanOrEqualTo(alignment.words().get(index).startMs());
    }
  }

  @Test
  void mergesCompoundWordsTheTranscriptSplitInTwo() {
    String script = "Three raincoats hung neatly, yet the oilskins were missing.";
    List<WordTiming> transcript =
        List.of(
            new WordTiming("three", 0, 200),
            new WordTiming("rain", 220, 420),
            new WordTiming("coats", 420, 700),
            new WordTiming("hung", 720, 900),
            new WordTiming("neatly", 920, 1150),
            new WordTiming("yet", 1200, 1300),
            new WordTiming("the", 1320, 1400),
            new WordTiming("oil", 1420, 1600),
            new WordTiming("skins", 1600, 1900),
            new WordTiming("were", 1920, 2050),
            new WordTiming("missing", 2100, 2400));

    ForcedAligner.Alignment alignment = ForcedAligner.align(script, transcript);

    // "rain coats" and "oil skins" are one word in the script: merging them back anchors both.
    assertThat(alignment.unmatched()).isEmpty();
    assertThat(alignment.matchRate()).isEqualTo(1.0);
    assertThat(alignment.words().get(1).word()).isEqualTo("raincoats");
    assertThat(alignment.words().get(1).startMs()).isEqualTo(220);
    assertThat(alignment.words().get(1).endMs()).isEqualTo(700);
    assertThat(alignment.words().get(6).word()).isEqualTo("oilskins");
    assertThat(alignment.words().get(6).startMs()).isEqualTo(1420);
    assertThat(alignment.words().get(6).endMs()).isEqualTo(1900);
  }

  @Test
  void acceptsASlightlyLowerMatchWhenTheUnanchoredWordsAreScattered() {
    String script = "one two three four five six seven eight nine ten";
    List<WordTiming> transcript =
        List.of(
            new WordTiming("one", 0, 100),
            new WordTiming("three", 200, 300),
            new WordTiming("four", 320, 420),
            new WordTiming("five", 440, 540),
            new WordTiming("six", 560, 660),
            new WordTiming("seven", 680, 780),
            new WordTiming("eight", 800, 900),
            new WordTiming("ten", 920, 1020));

    ForcedAligner.Alignment alignment = ForcedAligner.align(script, transcript);

    // 8 of 10 words anchored, each miss a single word: interpolation bridges them accurately.
    assertThat(alignment.matchRate()).isEqualTo(0.8);
    assertThat(alignment.unmatched()).containsExactly("two", "nine");
    assertThat(alignment.longestUnmatchedRun()).isEqualTo(1);
    assertThat(alignment.reliable()).isTrue();
  }

  @Test
  void rejectsARelaxedMatchWhenAWholeStretchIsMissing() {
    StringBuilder scriptText = new StringBuilder();
    List<WordTiming> transcript = new java.util.ArrayList<>();
    for (int index = 1; index <= 25; index++) {
      String word = "w" + index;
      scriptText.append(word).append(' ');
      if (index > 10 && index < 15) {
        continue; // w11..w14 were not heard at all
      }
      transcript.add(new WordTiming(word, index * 100, index * 100 + 90));
    }

    ForcedAligner.Alignment alignment = ForcedAligner.align(scriptText.toString(), transcript);

    // 21 of 25 words anchored (84 %) but a four-word stretch has no anchor: not reliable.
    assertThat(alignment.matchRate()).isEqualTo(0.84);
    assertThat(alignment.longestUnmatchedRun()).isEqualTo(4);
    assertThat(alignment.reliable()).isFalse();
  }

  @Test
  void reportsAnUnreliableAlignmentWhenTheTranscriptDoesNotMatchTheScript() {
    List<WordTiming> unrelated =
        List.of(
            new WordTiming("completely", 0, 200),
            new WordTiming("different", 220, 500),
            new WordTiming("words", 520, 800));

    ForcedAligner.Alignment alignment =
        ForcedAligner.align("The Forgotten Curse of King Midas struck at dawn.", unrelated);

    assertThat(alignment.reliable()).isFalse();
    assertThat(ForcedAligner.align("", unrelated).words()).isEmpty();
    assertThat(ForcedAligner.align("text", List.of()).words()).isEmpty();
  }
}
