package com.yippilo.studio.application.workspace.port;

import com.yippilo.studio.domain.workspace.Project;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProjectRepository {

  Optional<Project> findById(UUID id);

  List<Project> listByWorkspace(UUID workspaceId);

  void insert(Project project);

  void update(Project project);

  boolean deleteById(UUID id);

  boolean existsByWorkspaceAndName(UUID workspaceId, String name);
}
