package com.yippilo.studio.application.video.port;

import com.yippilo.studio.domain.video.VideoScene;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for the ordered scene manifest of a video project (FR-VID-002..010). */
public interface VideoSceneRepository {

  void insert(VideoScene scene);

  void update(VideoScene scene);

  void deleteById(UUID id);

  Optional<VideoScene> findById(UUID id);

  /** Scenes ordered by scene number. */
  List<VideoScene> listByProject(UUID projectId);

  int maxSceneNumber(UUID projectId);
}
