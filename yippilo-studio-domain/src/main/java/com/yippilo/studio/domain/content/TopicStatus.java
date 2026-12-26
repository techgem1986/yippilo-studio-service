package com.yippilo.studio.domain.content;

import java.util.Locale;

/** Lifecycle of a generated topic idea (FR-CONT-006/007). */
public enum TopicStatus {
  IDEA,
  SELECTED,
  USED;

  public static TopicStatus parse(String value) {
    try {
      return TopicStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (RuntimeException exception) {
      throw new IllegalArgumentException("Unknown topic status: " + value);
    }
  }
}
