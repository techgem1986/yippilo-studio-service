package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.TaskMapping;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskMappingRepository {

  List<TaskMapping> listAll();

  Optional<TaskMapping> findByTask(String task);

  void upsert(TaskMapping mapping);

  int clearForProvider(UUID providerId);
}
