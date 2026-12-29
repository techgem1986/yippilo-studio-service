package com.yippilo.studio.application.workspace.port;

import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.workspace.Workspace;
import com.yippilo.studio.domain.workspace.WorkspaceView;
import java.util.Optional;
import java.util.UUID;

public interface WorkspaceRepository {

  Optional<Workspace> findById(UUID id);

  Optional<Workspace> findByIdForUpdate(UUID id);

  /** Returns only workspaces where the user has an active membership. */
  PageResult<WorkspaceView> findForUser(UUID userId, int page, int size);

  void insert(Workspace workspace);

  void update(Workspace workspace);

  boolean deleteById(UUID id);

  /** Every workspace id, oldest first — used to provision per-workspace rows at startup. */
  java.util.List<UUID> findAllIds();
}
