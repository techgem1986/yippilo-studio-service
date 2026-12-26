package com.yippilo.studio.application.content.port;

import com.yippilo.studio.domain.content.Topic;
import com.yippilo.studio.domain.content.TopicStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TopicRepository {

  List<Topic> listBySeries(UUID seriesId);

  Optional<Topic> findById(UUID id);

  /** Inserts topics, silently skipping rows whose series-scoped lower(title) already exists. */
  List<Topic> insertIgnoreDuplicates(List<Topic> topics);

  boolean updateStatus(UUID id, TopicStatus status);

  /** Clears the SELECTED flag on every topic of the series except the given id. */
  int clearSelectedInSeries(UUID seriesId, UUID exceptTopicId);
}
