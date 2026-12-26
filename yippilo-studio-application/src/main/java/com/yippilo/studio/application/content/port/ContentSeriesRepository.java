package com.yippilo.studio.application.content.port;

import com.yippilo.studio.domain.content.ContentSeries;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ContentSeriesRepository {

  void insert(ContentSeries series);

  void update(ContentSeries series);

  Optional<ContentSeries> findById(UUID id);

  /** Loads the series with a row lock for serialised updates. */
  Optional<ContentSeries> findByIdForUpdate(UUID id);

  List<ContentSeries> listByWorkspace(UUID workspaceId);

  boolean deleteById(UUID id);

  boolean existsByWorkspaceAndName(UUID workspaceId, String name, UUID excludeId);
}
