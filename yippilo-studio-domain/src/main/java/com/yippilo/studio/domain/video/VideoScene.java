package com.yippilo.studio.domain.video;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One scene of a video project's timeline manifest (SRS §6.1 video_scenes). Scenes reference an
 * owned media asset (IMAGE for {@link VisualType#IMAGE}, VIDEO_CLIP for {@link VisualType#VIDEO});
 * the asset may be unassigned while the project is still a draft, but a render requires every scene
 * to resolve to an owned asset.
 */
public record VideoScene(
    UUID id,
    UUID projectId,
    int sceneNumber,
    VisualType visualType,
    UUID assetId,
    BigDecimal durationSeconds,
    MotionEffect motionEffect,
    TransitionKind transition,
    String narration,
    String subtitle,
    Instant createdAt,
    Instant updatedAt) {

  public static final BigDecimal MIN_DURATION = new BigDecimal("0.5");
  public static final BigDecimal MAX_DURATION = new BigDecimal("600");
  public static final int MAX_TEXT_LENGTH = 4000;

  public VideoScene {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(projectId, "projectId");
    if (sceneNumber < 1) {
      throw new IllegalArgumentException("sceneNumber must be >= 1");
    }
    Objects.requireNonNull(visualType, "visualType");
    Objects.requireNonNull(durationSeconds, "durationSeconds");
    if (durationSeconds.compareTo(MIN_DURATION) < 0
        || durationSeconds.compareTo(MAX_DURATION) > 0) {
      throw new IllegalArgumentException("durationSeconds must be between 0.5 and 600");
    }
    durationSeconds = durationSeconds.setScale(2, RoundingMode.HALF_UP);
    Objects.requireNonNull(motionEffect, "motionEffect");
    Objects.requireNonNull(transition, "transition");
    narration = narration == null ? "" : narration.trim();
    if (narration.length() > MAX_TEXT_LENGTH) {
      throw new IllegalArgumentException("narration must be at most 4000 characters");
    }
    subtitle = subtitle == null ? "" : subtitle.trim();
    if (subtitle.length() > MAX_TEXT_LENGTH) {
      throw new IllegalArgumentException("subtitle must be at most 4000 characters");
    }
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public VideoScene withSceneNumber(int newSceneNumber, Instant now) {
    return new VideoScene(
        id,
        projectId,
        newSceneNumber,
        visualType,
        assetId,
        durationSeconds,
        motionEffect,
        transition,
        narration,
        subtitle,
        createdAt,
        now);
  }
}
