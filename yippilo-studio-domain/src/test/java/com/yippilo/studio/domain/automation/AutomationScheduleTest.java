package com.yippilo.studio.domain.automation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Schedule arithmetic, timezone/DST handling and configuration validation (FR-AUTO-001..008). */
class AutomationScheduleTest {

  private static final Instant NOW = Instant.parse("2026-12-27T10:00:00Z");

  @Test
  void dailyScheduleResolvesTheNextWallClockSlotInTheConfiguredZone() {
    // 09:30 in Tokyo (UTC+9) has already passed at 10:00Z (19:00 local), so the slot is tomorrow.
    Instant next =
        AutomationSchedule.nextRunAfter(
            NOW, AutomationFrequency.DAILY, LocalTime.of(9, 30), List.of(), "Asia/Tokyo");
    assertThat(next).isEqualTo(Instant.parse("2026-12-28T00:30:00Z"));

    // 09:30 in Los Angeles (UTC-8) is still ahead today (02:00 local).
    Instant sameDay =
        AutomationSchedule.nextRunAfter(
            NOW, AutomationFrequency.DAILY, LocalTime.of(9, 30), List.of(), "America/Los_Angeles");
    assertThat(sameDay).isEqualTo(Instant.parse("2026-12-27T17:30:00Z"));
  }

  @Test
  void weeklySchedulePicksTheNextSelectedWeekday() {
    // 2026-12-27 is a Sunday (ISO weekday 7); Monday is 1, Wednesday is 3.
    Instant next =
        AutomationSchedule.nextRunAfter(
            NOW, AutomationFrequency.WEEKLY, LocalTime.of(8, 0), List.of(1, 3), "UTC");
    assertThat(next).isEqualTo(Instant.parse("2026-12-28T08:00:00Z"));
    Instant wednesday =
        AutomationSchedule.nextRunAfter(
            Instant.parse("2026-12-28T09:00:00Z"),
            AutomationFrequency.WEEKLY,
            LocalTime.of(8, 0),
            List.of(1, 3),
            "UTC");
    assertThat(wednesday).isEqualTo(Instant.parse("2026-12-30T08:00:00Z"));
  }

  @Test
  void daylightSavingTransitionsShiftTheSlotByTheZoneOffset() {
    ZoneId newYork = ZoneId.of("America/New_York");
    // Spring forward on 2026-03-08: 02:30 does not exist, so the wall-clock slot moves to 03:30
    // EDT.
    Instant spring =
        AutomationSchedule.nextRunAfter(
            ZonedDateTime.of(2026, 3, 7, 12, 0, 0, 0, newYork).toInstant(),
            AutomationFrequency.DAILY,
            LocalTime.of(2, 30),
            List.of(),
            newYork.getId());
    assertThat(ZonedDateTime.ofInstant(spring, newYork).toLocalTime())
        .isEqualTo(LocalTime.of(3, 30));
    assertThat(spring).isEqualTo(Instant.parse("2026-03-08T07:30:00Z"));

    // Fall back on 2026-11-01: 01:30 exists twice; the earlier (EDT, UTC-4) instant is used.
    Instant autumn =
        AutomationSchedule.nextRunAfter(
            ZonedDateTime.of(2026, 10, 31, 12, 0, 0, 0, newYork).toInstant(),
            AutomationFrequency.DAILY,
            LocalTime.of(1, 30),
            List.of(),
            newYork.getId());
    assertThat(autumn).isEqualTo(Instant.parse("2026-11-01T05:30:00Z"));
  }

  @Test
  void configurationValidatesRecurrenceDestinationsAndTimezones() {
    assertThatThrownBy(
            () -> config(AutomationFrequency.WEEKLY, List.of(), "UTC", List.of("YOUTUBE")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("WEEKLY");
    assertThatThrownBy(
            () -> config(AutomationFrequency.DAILY, List.of(), "Mars/Olympus", List.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("timezone");
    assertThatThrownBy(() -> config(AutomationFrequency.DAILY, List.of(), "UTC", List.of("TIKTOK")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("destinations");

    AutomationConfig config =
        config(AutomationFrequency.DAILY, List.of(5, 1, 5), "UTC", List.of("youtube"));
    assertThat(config.daysOfWeek()).containsExactly(1, 5);
    assertThat(config.destinations()).containsExactly("YOUTUBE");
    assertThat(config.isClaimable(NOW)).isTrue();
    assertThat(config.withPaused(true, "Budget exhausted", NOW).isClaimable(NOW)).isFalse();
  }

  private static AutomationConfig config(
      AutomationFrequency frequency,
      List<Integer> days,
      String timezone,
      List<String> destinations) {
    return new AutomationConfig(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        true,
        false,
        frequency,
        LocalTime.of(9, 0),
        days,
        timezone,
        destinations,
        List.of(),
        true,
        AutomationApprovalMode.MANUAL,
        AutomationApprovalMode.MANUAL,
        AutomationApprovalMode.MANUAL,
        Map.of(),
        NOW,
        null,
        null,
        UUID.randomUUID(),
        NOW,
        NOW);
  }
}
