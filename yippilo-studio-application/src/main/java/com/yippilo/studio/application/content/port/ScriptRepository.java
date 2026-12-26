package com.yippilo.studio.application.content.port;

import com.yippilo.studio.domain.content.Script;
import com.yippilo.studio.domain.content.ScriptVersion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ScriptRepository {

  void insert(Script script);

  void update(Script script);

  Optional<Script> findById(UUID id);

  /** Loads the script with a row lock for serialised version/approval changes. */
  Optional<Script> findByIdForUpdate(UUID id);

  Optional<Script> findByTopicId(UUID topicId);

  List<Script> listByWorkspace(UUID workspaceId, UUID seriesId);

  void insertVersion(ScriptVersion version);

  List<ScriptVersion> listVersions(UUID scriptId);
}
