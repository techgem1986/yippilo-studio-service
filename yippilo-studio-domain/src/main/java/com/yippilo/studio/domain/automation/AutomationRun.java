package com.yippilo.studio.domain.automation;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One automation workflow execution (FR-AUTO-001..012). A run is uniquely identified by its
 * configuration and scheduled slot, so a repeated scheduler tick or a worker restart cannot create
 * a duplicate run for the same slot. {@code stage} records the last step reached and {@code note}
 * explains why a run stopped (approval gate, budget, authorization or failure).
 */
public record AutomationRun(
    UUID id,
    UUID workspaceId,
    UUID configId,
    UUID seriesId,
    Instant scheduledFor,
    Instant startedAt,
    String trigger,
    RunOutcome outcome,
    AutomationStage stage,
    UUID producedScriptId,
    UUID producedVideoId,
    String note,
    Instant finishedAt) {

  /** Maximum length accepted for a run note. */
  public static final int MAX_NOTE_LENGTH = 1000;

  public AutomationRun {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(configId, "configId");
    Objects.requireNonNull(seriesId, "seriesId");
    Objects.requireNonNull(scheduledFor, "scheduledFor");
    Objects.requireNonNull(startedAt, "startedAt");
    if (trigger == null || trigger.isBlank()) {
      throw new IllegalArgumentException("trigger is required");
    }
    Objects.requireNonNull(outcome, "outcome");
    Objects.requireNonNull(stage, "stage");
    if (note != null && note.length() > MAX_NOTE_LENGTH) {
      throw new IllegalArgumentException("note must be at most " + MAX_NOTE_LENGTH + " characters");
    }
  }

  public AutomationRun withProgress(AutomationStage nextStage, UUID scriptId, UUID videoId) {
    return new AutomationRun(
        id,
        workspaceId,
        configId,
        seriesId,
        scheduledFor,
        startedAt,
        trigger,
        outcome,
        nextStage,
        scriptId == null ? producedScriptId : scriptId,
        videoId == null ? producedVideoId : videoId,
        note,
        finishedAt);
  }

  public AutomationRun finish(
      RunOutcome finalOutcome,
      AutomationStage finalStage,
      String finalNote,
      UUID scriptId,
      UUID videoId,
      Instant finishedAt) {
    return new AutomationRun(
        id,
        workspaceId,
        configId,
        seriesId,
        scheduledFor,
        startedAt,
        trigger,
        finalOutcome,
        finalStage,
        scriptId == null ? producedScriptId : scriptId,
        videoId == null ? producedVideoId : videoId,
        finalNote,
        finishedAt);
  }
}
