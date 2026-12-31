package com.yippilo.studio.domain.content;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SpeechVoiceCatalogTest {

  @Test
  void resolvesStudioVoicesToProviderVoiceIds() {
    SpeechVoiceCatalog.Selection elevenLabs =
        SpeechVoiceCatalog.resolve("elevenlabs", "zara", "English");
    assertThat(elevenLabs.voice()).isEqualTo("cgSgspJ2msm6clMCkdW9");
    assertThat(elevenLabs.modelOverride()).isNull();

    // Case-insensitive studio voice ids.
    assertThat(SpeechVoiceCatalog.resolve("ELEVENLABS", "ZARA", "Spanish").voice())
        .isEqualTo("cgSgspJ2msm6clMCkdW9");

    // Deepgram encodes the voice (and language) in the model id: English only.
    SpeechVoiceCatalog.Selection deepgram =
        SpeechVoiceCatalog.resolve("deepgram", "zara", "English");
    assertThat(deepgram.voice()).isNull();
    assertThat(deepgram.modelOverride()).isEqualTo("aura-stella-en");
    assertThat(SpeechVoiceCatalog.resolve("deepgram", "zara", "Spanish").isEmpty()).isTrue();
    assertThat(SpeechVoiceCatalog.resolve("deepgram", "maya", "English").isEmpty()).isTrue();
  }

  @Test
  void ignoresUnknownVoicesProvidersAndLanguages() {
    assertThat(SpeechVoiceCatalog.resolve("elevenlabs", "Serena · English (warm)", "English"))
        .isEqualTo(SpeechVoiceCatalog.Selection.NONE);
    assertThat(SpeechVoiceCatalog.resolve("other-provider", "zara", "English"))
        .isEqualTo(SpeechVoiceCatalog.Selection.NONE);
    assertThat(SpeechVoiceCatalog.resolve(null, "zara", "English"))
        .isEqualTo(SpeechVoiceCatalog.Selection.NONE);

    assertThat(SpeechVoiceCatalog.isStudioVoice("zara")).isTrue();
    assertThat(SpeechVoiceCatalog.isStudioVoice("Zara")).isTrue();
    assertThat(SpeechVoiceCatalog.isStudioVoice("Serena · English (warm)")).isFalse();
    assertThat(SpeechVoiceCatalog.canonicalStudioVoice("ZARA")).isEqualTo("zara");
    assertThat(SpeechVoiceCatalog.canonicalStudioVoice("unknown")).isNull();
  }

  @Test
  void mapsStudioLanguageLabelsToIsoCodes() {
    assertThat(SpeechVoiceCatalog.languageCode("Spanish")).contains("es");
    assertThat(SpeechVoiceCatalog.languageCode("es")).contains("es");
    assertThat(SpeechVoiceCatalog.languageCode("English")).contains("en");
    assertThat(SpeechVoiceCatalog.languageCode("Spanish (Latin America)")).contains("es");
    assertThat(SpeechVoiceCatalog.languageCode("ja")).contains("ja");
    assertThat(SpeechVoiceCatalog.languageCode(" ")).isEmpty();
  }
}
