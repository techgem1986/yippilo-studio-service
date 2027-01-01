package com.yippilo.studio.application.automation.port;

import java.util.Optional;
import java.util.UUID;

/** Persistent work queue. A started run is never automatically claimed a second time. */
public interface AutomationDispatchQueue extends AutomationRunDispatcher {

  Optional<UUID> claimNext();

  void markFinished(UUID runId);
}
