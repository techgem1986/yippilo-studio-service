package com.yippilo.studio.domain.automation;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * Timezone-aware recurrence arithmetic for automation schedules (FR-AUTO-004). Slots are resolved
 * as wall-clock times in the configuration's zone, so daylight-saving transitions shift the run by
 * the offset change instead of drifting (a time inside a spring-forward gap moves to the next valid
 * instant, as {@link ZonedDateTime#of} defines).
 */
public final class AutomationSchedule {

  private AutomationSchedule() {}

  /**
   * First scheduled slot strictly after {@code after} for the given recurrence. Iterates at most
   * nine days ahead, which always contains the next DAILY slot and the next WEEKLY slot for any
   * non-empty weekday set.
   */
  public static Instant nextRunAfter(
      Instant after,
      AutomationFrequency frequency,
      LocalTime timeOfDay,
      List<Integer> daysOfWeek,
      String timezone) {
    ZoneId zone = ZoneId.of(timezone);
    LocalDate start = after.atZone(zone).toLocalDate();
    for (int offset = 0; offset <= 8; offset++) {
      LocalDate date = start.plusDays(offset);
      if (frequency == AutomationFrequency.WEEKLY
          && (daysOfWeek == null || !daysOfWeek.contains(date.getDayOfWeek().getValue()))) {
        continue;
      }
      Instant candidate = ZonedDateTime.of(date, timeOfDay, zone).toInstant();
      if (candidate.isAfter(after)) {
        return candidate;
      }
    }
    return after.plus(Duration.ofDays(1));
  }

  /** Next slot using the configuration's own recurrence. */
  public static Instant nextRunAfter(AutomationConfig config, Instant after) {
    return nextRunAfter(
        after, config.frequency(), config.timeOfDay(), config.daysOfWeek(), config.timezone());
  }
}
