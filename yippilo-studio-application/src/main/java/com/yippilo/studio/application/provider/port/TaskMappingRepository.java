package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.TaskMapping;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskMappingRepository {

  List<TaskMapping> listAll(UUID workspaceId);

  Optional<TaskMapping> findByTask(UUID workspaceId, String task);

  void upsert(UUID workspaceId, TaskMapping mapping);

  int clearForWorkspaceAndProvider(UUID workspaceId, UUID providerId);
}
