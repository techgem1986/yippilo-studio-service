package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.social.EngagementSnapshot;
import com.yippilo.studio.domain.social.PublishingJob;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for engagement snapshots (FR-SOC-014). */
public interface EngagementRepository {

  void insert(EngagementSnapshot snapshot);

  Optional<EngagementSnapshot> findLatestForJob(UUID jobId);

  List<EngagementSnapshot> listByWorkspace(UUID workspaceId, int limit);

  List<PublishingJob> listPublishedByWorkspace(UUID workspaceId);
}
