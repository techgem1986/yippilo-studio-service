package com.yippilo.studio.application.video.port;

import com.yippilo.studio.domain.video.VideoRender;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for immutable render attempts and history (FR-VID-015/016). */
public interface VideoRenderRepository {

  void insert(VideoRender render);

  void update(VideoRender render);

  Optional<VideoRender> findById(UUID id);

  Optional<VideoRender> findByIdForUpdate(UUID id);

  /** Renders of a project, newest first. */
  List<VideoRender> listByProject(UUID projectId);

  int maxVersion(UUID projectId);

  Optional<VideoRender> findLatestSucceeded(UUID projectId);

  Optional<VideoRender> findLatestByJobId(UUID jobId);

  /** Renders left QUEUED or RUNNING (used for startup reconciliation with their jobs). */
  List<VideoRender> listUnfinished();
}
