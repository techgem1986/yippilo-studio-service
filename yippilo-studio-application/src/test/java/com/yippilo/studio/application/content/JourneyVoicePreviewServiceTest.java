package com.yippilo.studio.application.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.provider.ProviderInvocationService.GenerateSpeechCommand;
import com.yippilo.studio.application.provider.ProviderInvocationService.MediaInvocationOutcome;
import com.yippilo.studio.application.provider.ai.SpeechGenerationProvider;
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.provider.CostType;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class JourneyVoicePreviewServiceTest {

  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID ACTOR_ID = USER_ID;
  private static final UUID PROVIDER_ID = UUID.randomUUID();
  private static final UUID MODEL_ID = UUID.randomUUID();

  private ProviderInvocationService invocationService;
  private JourneyVoicePreviewService service;

  @BeforeEach
  void setUp() {
    invocationService = mock(ProviderInvocationService.class);
    service = new JourneyVoicePreviewService(invocationService);
    SpeechGenerationProvider.SpeechGenerationResult result =
        new SpeechGenerationProvider.SpeechGenerationResult(
            new byte[] {1, 2, 3}, "audio/mpeg", TokenUsage.none(), "req", 12);
    when(invocationService.generateSpeech(any()))
        .thenReturn(
            new MediaInvocationOutcome<>(
                result,
                PROVIDER_ID,
                MODEL_ID,
                false,
                CostType.ESTIMATED,
                BigDecimal.ZERO,
                "USD",
                null));
  }

  @Test
  void speaksTheSampleWithTheStudioVoiceAndChosenLanguage() {
    JourneyVoicePreviewService.VoicePreview preview =
        service.preview(ACTOR_ID, USER_ID, "ZARA", "Spanish");

    ArgumentCaptor<GenerateSpeechCommand> command =
        ArgumentCaptor.forClass(GenerateSpeechCommand.class);
    verify(invocationService).generateSpeech(command.capture());
    assertThat(command.getValue().voice()).isEqualTo("zara");
    assertThat(command.getValue().language()).isEqualTo("Spanish");
    assertThat(command.getValue().text()).contains("Hola, soy Zara").contains("narración");
    assertThat(command.getValue().userId()).isEqualTo(USER_ID);
    assertThat(command.getValue().actorUserId()).isEqualTo(ACTOR_ID);

    assertThat(preview.audio()).containsExactly(1, 2, 3);
    assertThat(preview.mimeType()).isEqualTo("audio/mpeg");
    assertThat(preview.voiceId()).isEqualTo("zara");
    assertThat(preview.language()).isEqualTo("Spanish");
  }

  @Test
  void defaultsToEnglishWhenNoLanguageIsGiven() {
    service.preview(ACTOR_ID, USER_ID, "adam", null);

    ArgumentCaptor<GenerateSpeechCommand> command =
        ArgumentCaptor.forClass(GenerateSpeechCommand.class);
    verify(invocationService).generateSpeech(command.capture());
    assertThat(command.getValue().language()).isEqualTo("English");
    assertThat(command.getValue().text()).contains("Hi, I'm Adam");
  }

  @Test
  void rejectsUnknownStudioVoices() {
    assertThatThrownBy(() -> service.preview(ACTOR_ID, USER_ID, "not-a-voice", "English"))
        .isInstanceOf(ApplicationException.class)
        .extracting(error -> ((ApplicationException) error).code())
        .isEqualTo("UNKNOWN_VOICE");
  }
}
