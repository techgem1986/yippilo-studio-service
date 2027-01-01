package com.yippilo.studio.domain.content;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A content series: the automation and production unit (FR-CONT-001..005). The domain enforces
 * validation ranges and field formats; user ownership is verified by application services.
 */
public record ContentSeries(
    UUID id,
    UUID userId,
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
    List<String> backgroundMusic,
    String captionStyle,
    List<String> visualEffects,
    boolean automationEnabled,
    ApprovalMode approvalMode,
    SeriesSchedule schedule,
    SeriesBudget budget,
    Instant createdAt,
    Instant updatedAt,
    SeriesMode mode,
    Branding branding,
    boolean generateMusicWhenNoPreset) {

  /** Existing callers retain the legacy generated-music fallback. */
  public ContentSeries(
      UUID id,
      UUID userId,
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
      List<String> backgroundMusic,
      String captionStyle,
      List<String> visualEffects,
      boolean automationEnabled,
      ApprovalMode approvalMode,
      SeriesSchedule schedule,
      SeriesBudget budget,
      Instant createdAt,
      Instant updatedAt,
      SeriesMode mode,
      Branding branding) {
    this(
        id, userId, name, nicheId, nicheName, language, tone, audience, targetDurationSeconds,
        aspectRatio, visualStyle, narrationVoice, backgroundMusic, captionStyle, visualEffects,
        automationEnabled, approvalMode, schedule, budget, createdAt, updatedAt, mode, branding,
        true);
  }

  /** Convenience constructor for callers that predate branding (branding off). */
  public ContentSeries(
      UUID id,
      UUID userId,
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
      List<String> backgroundMusic,
      String captionStyle,
      List<String> visualEffects,
      boolean automationEnabled,
      ApprovalMode approvalMode,
      SeriesSchedule schedule,
      SeriesBudget budget,
      Instant createdAt,
      Instant updatedAt,
      SeriesMode mode) {
    this(
        id,
        userId,
        name,
        nicheId,
        nicheName,
        language,
        tone,
        audience,
        targetDurationSeconds,
        aspectRatio,
        visualStyle,
        narrationVoice,
        backgroundMusic,
        captionStyle,
        visualEffects,
        automationEnabled,
        approvalMode,
        schedule,
        budget,
        createdAt,
        updatedAt,
        mode,
        Branding.NONE);
  }

  /** Convenience constructor for callers that predate the series/one-time discriminator. */
  public ContentSeries(
      UUID id,
      UUID userId,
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
      List<String> backgroundMusic,
      String captionStyle,
      List<String> visualEffects,
      boolean automationEnabled,
      ApprovalMode approvalMode,
      SeriesSchedule schedule,
      SeriesBudget budget,
      Instant createdAt,
      Instant updatedAt) {
    this(
        id,
        userId,
        name,
        nicheId,
        nicheName,
        language,
        tone,
        audience,
        targetDurationSeconds,
        aspectRatio,
        visualStyle,
        narrationVoice,
        backgroundMusic,
        captionStyle,
        visualEffects,
        automationEnabled,
        approvalMode,
        schedule,
        budget,
        createdAt,
        updatedAt,
        SeriesMode.SERIES,
        Branding.NONE);
  }

  public ContentSeries {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
    name = requireText(name, "name", 160);
    nicheName = nicheName == null ? "" : nicheName.trim();
    language = requireText(language, "language", 64);
    tone = requireText(tone, "tone", 80);
    audience = optionalText(audience, "audience", 200);
    if (targetDurationSeconds < 10 || targetDurationSeconds > 3600) {
      throw new IllegalArgumentException("targetDurationSeconds must be between 10 and 3600");
    }
    Objects.requireNonNull(aspectRatio, "aspectRatio");
    visualStyle = requireText(visualStyle, "visualStyle", 200);
    narrationVoice = optionalText(narrationVoice, "narrationVoice", 160);
    backgroundMusic = JourneyCatalog.knownMusicPresets(backgroundMusic, "backgroundMusic");
    captionStyle = JourneyCatalog.knownCaptionStyle(captionStyle);
    visualEffects = JourneyCatalog.knownVisualEffects(visualEffects, "visualEffects");
    Objects.requireNonNull(approvalMode, "approvalMode");
    schedule = schedule == null ? SeriesSchedule.defaultSchedule() : schedule;
    budget = budget == null ? SeriesBudget.defaultBudget() : budget;
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
    mode = mode == null ? SeriesMode.SERIES : mode;
    branding = branding == null ? Branding.NONE : branding;
  }

  public ContentSeries withNiche(java.util.UUID newNicheId, String newNicheName) {
    return new ContentSeries(
        id,
        userId,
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
        backgroundMusic,
        captionStyle,
        visualEffects,
        automationEnabled,
        approvalMode,
        schedule,
        budget,
        createdAt,
        updatedAt,
        mode,
        branding,
        generateMusicWhenNoPreset);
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
      List<String> newBackgroundMusic,
      String newCaptionStyle,
      List<String> newVisualEffects,
      Boolean newAutomationEnabled,
      ApprovalMode newApprovalMode,
      SeriesSchedule newSchedule,
      SeriesBudget newBudget,
      Branding newBranding,
      Instant now) {
    return new ContentSeries(
        id,
        userId,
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
        newBackgroundMusic == null ? backgroundMusic : newBackgroundMusic,
        newCaptionStyle == null ? captionStyle : newCaptionStyle,
        newVisualEffects == null ? visualEffects : newVisualEffects,
        newAutomationEnabled == null ? automationEnabled : newAutomationEnabled,
        newApprovalMode == null ? approvalMode : newApprovalMode,
        newSchedule == null ? schedule : newSchedule,
        newBudget == null ? budget : newBudget,
        createdAt,
        now,
        mode,
        newBranding == null ? branding : newBranding,
        generateMusicWhenNoPreset);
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
