package com.yippilo.studio.domain.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ContentSeriesTest {

  private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

  private ContentSeries sample() {
    return new ContentSeries(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "Tech in 60 Seconds",
        null,
        "AI & Consumer Tech",
        "English",
        "Conversational",
        "Tech-curious professionals",
        60,
        AspectRatio.PORTRAIT,
        "Cinematic",
        "Serena · English (warm)",
        List.of("creepy-melody", "horror-piano"),
        "karaoke",
        List.of("GLITCH"),
        false,
        ApprovalMode.REVIEW_BEFORE_PUBLISH,
        new SeriesSchedule(ScheduleFrequency.WEEKLY, List.of(1, 3, 5), "09:00"),
        new SeriesBudget(new BigDecimal("5"), new BigDecimal("100"), "usd"),
        NOW,
        NOW);
  }

  @Test
  void normalisesAndValidatesSeriesFields() {
    ContentSeries series = sample();

    assertThat(series.budget().currency()).isEqualTo("USD");
    assertThat(series.schedule().daysOfWeek()).containsExactly(1, 3, 5);
    assertThat(series.narrationVoice()).isEqualTo("Serena · English (warm)");
    assertThat(series.backgroundMusic()).containsExactly("creepy-melody", "horror-piano");
    assertThat(series.captionStyle()).isEqualTo("karaoke");
    assertThat(series.visualEffects()).containsExactly("GLITCH");
  }

  @Test
  void canonicalisesJourneyPresetsAndRejectsUnknownOnes() {
    ContentSeries series =
        new ContentSeries(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "Journey series",
            null,
            "Scary stories",
            "English",
            "Calm",
            "Horror fans",
            40,
            AspectRatio.PORTRAIT,
            "Creepy Comic",
            "Zara · English (Conversational)",
            List.of(" Creepy-Melody ", "creepy-melody", "HORROR-PIANO"),
            " Karaoke ",
            List.of("glitch", "Glitch"),
            false,
            ApprovalMode.FULLY_AUTOMATED,
            SeriesSchedule.defaultSchedule(),
            SeriesBudget.defaultBudget(),
            NOW,
            NOW);

    assertThat(series.backgroundMusic()).containsExactly("creepy-melody", "horror-piano");
    assertThat(series.captionStyle()).isEqualTo("karaoke");
    assertThat(series.visualEffects()).containsExactly("GLITCH");

    assertThatThrownBy(() ->
            new ContentSeries(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Bad music",
                null,
                "Niche",
                "English",
                "Tone",
                "Audience",
                40,
                AspectRatio.PORTRAIT,
                "Cinematic",
                "",
                List.of("not-a-preset"),
                "",
                List.of(),
                false,
                ApprovalMode.FULLY_AUTOMATED,
                SeriesSchedule.defaultSchedule(),
                SeriesBudget.defaultBudget(),
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("backgroundMusic");
    assertThatThrownBy(() ->
            new ContentSeries(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Bad caption",
                null,
                "Niche",
                "English",
                "Tone",
                "Audience",
                40,
                AspectRatio.PORTRAIT,
                "Cinematic",
                "",
                List.of(),
                "neon-unicorn",
                List.of(),
                false,
                ApprovalMode.FULLY_AUTOMATED,
                SeriesSchedule.defaultSchedule(),
                SeriesBudget.defaultBudget(),
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("captionStyle");
    assertThatThrownBy(() ->
            new ContentSeries(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Bad effect",
                null,
                "Niche",
                "English",
                "Tone",
                "Audience",
                40,
                AspectRatio.PORTRAIT,
                "Cinematic",
                "",
                List.of(),
                "",
                List.of("EXPLODE"),
                false,
                ApprovalMode.FULLY_AUTOMATED,
                SeriesSchedule.defaultSchedule(),
                SeriesBudget.defaultBudget(),
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("visualEffects");
  }

  @Test
  void rejectsOutOfRangeDurationAndUnknownEnums() {
    assertThatThrownBy(() ->
            new ContentSeries(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Name",
                null,
                "Niche",
                "English",
                "Tone",
                "Audience",
                5,
                AspectRatio.PORTRAIT,
                "Cinematic",
                "",
                List.of(),
                "",
                List.of(),
                false,
                ApprovalMode.FULLY_CONTROLLED,
                SeriesSchedule.defaultSchedule(),
                SeriesBudget.defaultBudget(),
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("targetDurationSeconds");
    assertThatThrownBy(() -> ApprovalMode.parse("NOPE"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AspectRatio.parse("4:3")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void partialUpdateKeepsUnspecifiedFields() {
    ContentSeries series = sample();
    Instant later = NOW.plusSeconds(60);

    ContentSeries updated =
        series.update(
            null,
            null,
            "Punchy",
            null,
            90,
            AspectRatio.LANDSCAPE,
            null,
            null,
            null,
            null,
            null,
            true,
            ApprovalMode.FULLY_AUTOMATED,
            null,
            null,
            null,
            later);

    assertThat(updated.name()).isEqualTo(series.name());
    assertThat(updated.tone()).isEqualTo("Punchy");
    assertThat(updated.targetDurationSeconds()).isEqualTo(90);
    assertThat(updated.aspectRatio()).isEqualTo(AspectRatio.LANDSCAPE);
    assertThat(updated.automationEnabled()).isTrue();
    assertThat(updated.approvalMode()).isEqualTo(ApprovalMode.FULLY_AUTOMATED);
    assertThat(updated.createdAt()).isEqualTo(series.createdAt());
    assertThat(updated.updatedAt()).isEqualTo(later);
  }

  @Test
  void scheduleAndBudgetRoundTripThroughJsonMaps() {
    SeriesSchedule schedule =
        SeriesSchedule.fromMap(
            Map.of("frequency", "DAILY", "daysOfWeek", List.of(5, 1, 5), "timeOfDay", "07:30"));
    assertThat(schedule.frequency()).isEqualTo(ScheduleFrequency.DAILY);
    assertThat(schedule.daysOfWeek()).containsExactly(1, 5);
    assertThat(schedule.toMap()).containsEntry("timeOfDay", "07:30");

    SeriesBudget budget =
        SeriesBudget.fromMap(Map.of("dailyLimit", 2.5, "monthlyLimit", "40", "currency", "eur"));
    assertThat(budget.dailyLimit()).isEqualByComparingTo("2.5");
    assertThat(budget.monthlyLimit()).isEqualByComparingTo("40");
    assertThat(budget.currency()).isEqualTo("EUR");
    assertThat(SeriesBudget.fromMap(Map.of()).dailyLimit()).isEqualByComparingTo("0");

    assertThatThrownBy(() -> SeriesSchedule.fromMap(Map.of("frequency", "HOURLY")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SeriesSchedule.fromMap(Map.of("timeOfDay", "25:00")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SeriesBudget.fromMap(Map.of("monthlyLimit", -1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
