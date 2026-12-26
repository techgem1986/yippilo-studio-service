package com.yippilo.studio.application.content.port;

import com.yippilo.studio.domain.content.Niche;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NicheRepository {

  List<Niche> listByWorkspace(UUID workspaceId);

  Optional<Niche> findById(UUID id);

  Optional<Niche> findByWorkspaceAndNameIgnoreCase(UUID workspaceId, String name);

  void insert(Niche niche);

  /**
   * Returns the workspace niche with that case-insensitive name, inserting {@code candidate} when
   * it does not exist yet. Used when creating a series from a free-text niche name.
   */
  Niche upsertByName(Niche candidate);
}
