package com.yippilo.studio.domain.content;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Publishing cadence stored as JSONB on a content series (FR-AUTO-004). Days of week follow the
 * JavaScript {@code Date.getDay()} convention: 0 = Sunday … 6 = Saturday.
 */
public record SeriesSchedule(
    ScheduleFrequency frequency, List<Integer> daysOfWeek, String timeOfDay) {

  private static final Pattern TIME_OF_DAY = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

  public SeriesSchedule {
    frequency = frequency == null ? ScheduleFrequency.WEEKLY : frequency;
    List<Integer> days = new ArrayList<>();
    if (daysOfWeek != null) {
      for (Integer day : daysOfWeek) {
        if (day == null || day < 0 || day > 6) {
          throw new IllegalArgumentException("schedule.daysOfWeek values must be 0..6");
        }
        if (!days.contains(day)) {
          days.add(day);
        }
      }
    }
    days.sort(Integer::compareTo);
    daysOfWeek = List.copyOf(days);
    timeOfDay = timeOfDay == null || timeOfDay.isBlank() ? "09:00" : timeOfDay.trim();
    if (!TIME_OF_DAY.matcher(timeOfDay).matches()) {
      throw new IllegalArgumentException("schedule.timeOfDay must be HH:mm");
    }
  }

  public static SeriesSchedule defaultSchedule() {
    return new SeriesSchedule(ScheduleFrequency.WEEKLY, List.of(), "09:00");
  }

  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("frequency", frequency.name());
    map.put("daysOfWeek", daysOfWeek);
    map.put("timeOfDay", timeOfDay);
    return map;
  }

  public static SeriesSchedule fromMap(Map<String, Object> raw) {
    if (raw == null || raw.isEmpty()) {
      return defaultSchedule();
    }
    ScheduleFrequency parsedFrequency = ScheduleFrequency.WEEKLY;
    Object frequencyValue = raw.get("frequency");
    if (frequencyValue != null) {
      try {
        parsedFrequency =
            ScheduleFrequency.valueOf(frequencyValue.toString().trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException exception) {
        throw new IllegalArgumentException("schedule.frequency must be DAILY or WEEKLY");
      }
    }
    List<Integer> days = new ArrayList<>();
    Object daysValue = raw.get("daysOfWeek");
    if (daysValue instanceof Collection<?> collection) {
      for (Object day : collection) {
        if (day instanceof Number number) {
          days.add(number.intValue());
        } else if (day != null) {
          try {
            days.add(Integer.parseInt(day.toString().trim()));
          } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("schedule.daysOfWeek values must be 0..6");
          }
        }
      }
    }
    Object timeValue = raw.get("timeOfDay");
    return new SeriesSchedule(
        parsedFrequency, days, timeValue == null ? null : timeValue.toString());
  }
}
