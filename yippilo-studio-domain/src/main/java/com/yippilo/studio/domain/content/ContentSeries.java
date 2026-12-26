package com.yippilo.studio.domain.content;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A content series: the automation and production unit (FR-CONT-001..005). The domain enforces
 * validation ranges and field formats; workspace ownership is verified by application services.
 */
public record ContentSeries(
    UUID id,
    UUID workspaceId,
    UUID projectId,
    String name,
    UUID nicheId,
    String nicheName,
    String language,
    String tone,
    String audience,
    int targetDurationSeconds,
    AspectRatio aspectRatio,
    String visualStyle,
    String narrationVoice,
    boolean automationEnabled,
    ApprovalMode approvalMode,
    SeriesSchedule schedule,
    SeriesBudget budget,
    Instant createdAt,
    Instant updatedAt) {

  public ContentSeries {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(projectId, "projectId");
    name = requireText(name, "name", 160);
    nicheName = nicheName == null ? "" : nicheName.trim();
    language = requireText(language, "language", 64);
    tone = requireText(tone, "tone", 80);
    audience = optionalText(audience, "audience", 200);
    if (targetDurationSeconds < 10 || targetDurationSeconds > 3600) {
      throw new IllegalArgumentException("targetDurationSeconds must be between 10 and 3600");
    }
    Objects.requireNonNull(aspectRatio, "aspectRatio");
    visualStyle = requireText(visualStyle, "visualStyle", 120);
    narrationVoice = optionalText(narrationVoice, "narrationVoice", 160);
    Objects.requireNonNull(approvalMode, "approvalMode");
    schedule = schedule == null ? SeriesSchedule.defaultSchedule() : schedule;
    budget = budget == null ? SeriesBudget.defaultBudget() : budget;
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public ContentSeries withNiche(java.util.UUID newNicheId, String newNicheName) {
    return new ContentSeries(
        id,
        workspaceId,
        projectId,
        name,
        newNicheId,
        newNicheName,
        language,
        tone,
        audience,
        targetDurationSeconds,
        aspectRatio,
        visualStyle,
        narrationVoice,
        automationEnabled,
        approvalMode,
        schedule,
        budget,
        createdAt,
        updatedAt);
  }

  /** Applies a partial update; null fields keep their current value. */
  public ContentSeries update(
      String newName,
      String newLanguage,
      String newTone,
      String newAudience,
      Integer newTargetDurationSeconds,
      AspectRatio newAspectRatio,
      String newVisualStyle,
      String newNarrationVoice,
      Boolean newAutomationEnabled,
      ApprovalMode newApprovalMode,
      SeriesSchedule newSchedule,
      SeriesBudget newBudget,
      Instant now) {
    return new ContentSeries(
        id,
        workspaceId,
        projectId,
        newName == null ? name : newName,
        nicheId,
        nicheName,
        newLanguage == null ? language : newLanguage,
        newTone == null ? tone : newTone,
        newAudience == null ? audience : newAudience,
        newTargetDurationSeconds == null ? targetDurationSeconds : newTargetDurationSeconds,
        newAspectRatio == null ? aspectRatio : newAspectRatio,
        newVisualStyle == null ? visualStyle : newVisualStyle,
        newNarrationVoice == null ? narrationVoice : newNarrationVoice,
        newAutomationEnabled == null ? automationEnabled : newAutomationEnabled,
        newApprovalMode == null ? approvalMode : newApprovalMode,
        newSchedule == null ? schedule : newSchedule,
        newBudget == null ? budget : newBudget,
        createdAt,
        now);
  }

  private static String requireText(String value, String field, int max) {
    if (value == null || value.isBlank() || value.trim().length() > max) {
      throw new IllegalArgumentException(field + " must be 1.." + max + " characters");
    }
    return value.trim();
  }

  private static String optionalText(String value, String field, int max) {
    if (value == null) {
      return "";
    }
    String trimmed = value.trim();
    if (trimmed.length() > max) {
      throw new IllegalArgumentException(field + " must be at most " + max + " characters");
    }
    return trimmed;
  }
}
