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

  List<ContentSeries> listByUser(UUID userId);

  /** Lists only series of one kind (the Series page reads SERIES; ONE_TIME runs stay hidden). */
  List<ContentSeries> listByUserMode(
      UUID userId, com.yippilo.studio.domain.content.SeriesMode mode);

  boolean deleteById(UUID id);

  boolean existsByUserAndName(UUID userId, String name, UUID excludeId);
}
