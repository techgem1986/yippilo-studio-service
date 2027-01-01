package com.yippilo.studio.domain.provider;

import java.util.Optional;

/**
 * Generation tasks that are routed to a configured default model (FR-AI-007). Each task requires
 * exactly one capability; routing must reject models that do not declare it.
 */
public enum TaskType {
  TOPIC_IDEATION(Capability.TEXT),
  SCRIPT_GENERATION(Capability.TEXT),
  IMAGE_GENERATION(Capability.IMAGE),
  VIDEO_GENERATION(Capability.VIDEO),
  VOICE_GENERATION(Capability.SPEECH),
  SPEECH_TO_TEXT(Capability.TRANSCRIBE),
  MUSIC_GENERATION(Capability.MUSIC),
  /**
   * Reads a generated picture — OCR for stray lettering and a subject/action verdict (P2.3). Routed
   * like any other task, so an operator points it at a vision model and an unmapped task is an
   * explicit "unavailable" rather than a silent pass.
   */
  VISUAL_CHECK(Capability.VISION);

  private final Capability requiredCapability;

  TaskType(Capability requiredCapability) {
    this.requiredCapability = requiredCapability;
  }

  public Capability requiredCapability() {
    return requiredCapability;
  }

  public static Optional<TaskType> parse(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(TaskType.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT)));
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }
}
