package com.yippilo.studio.application.video.port;

import com.yippilo.studio.domain.video.QualityOverride;
import java.util.Optional;
import java.util.UUID;

/** Storage of the audited creator overrides of the publication quality gate (P3.3). */
public interface QualityOverrideRepository {

  /** The override recorded for one render attempt, if any. */
  Optional<QualityOverride> findByRenderId(UUID renderId);

  /** Records an override; a render can carry at most one. */
  void insert(QualityOverride override);
}
