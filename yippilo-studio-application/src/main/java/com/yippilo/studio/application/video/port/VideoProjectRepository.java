package com.yippilo.studio.application.video.port;

import com.yippilo.studio.domain.video.VideoProject;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for video projects (FR-VID-001..016). */
public interface VideoProjectRepository {

  void insert(VideoProject project);

  void update(VideoProject project);

  Optional<VideoProject> findById(UUID id);

  /** Loads the project with a row lock for serialised manifest revision and render allocation. */
  Optional<VideoProject> findByIdForUpdate(UUID id);

  List<VideoProject> listByWorkspace(UUID workspaceId);

  boolean deleteById(UUID id);
}
