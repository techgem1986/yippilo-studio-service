package com.yippilo.studio.domain.content;

import java.util.Objects;
import java.util.UUID;

/**
 * One scene derived from a script's {@code [SCENE n]} blocks. Scenes are derived deterministically
 * from the script body at read time until the video-project manifest (Phase 6) persists them.
 */
public record ScriptScene(
    UUID id, int index, String narration, String visualPrompt, int durationSeconds) {

  public ScriptScene {
    Objects.requireNonNull(id, "id");
    if (index < 1) {
      throw new IllegalArgumentException("scene index must be >= 1");
    }
    narration = narration == null ? "" : narration.trim();
    visualPrompt = visualPrompt == null ? "" : visualPrompt.trim();
    if (durationSeconds < 1) {
      throw new IllegalArgumentException("scene durationSeconds must be >= 1");
    }
  }
}
