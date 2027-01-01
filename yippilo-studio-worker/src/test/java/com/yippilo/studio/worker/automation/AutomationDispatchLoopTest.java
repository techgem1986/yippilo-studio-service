package com.yippilo.studio.worker.automation;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.automation.AutomationWorkflowService;
import com.yippilo.studio.application.automation.port.AutomationDispatchQueue;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AutomationDispatchLoopTest {

  @Test
  void executesClaimedRunAndMarksItFinished() {
    AutomationDispatchQueue queue = mock(AutomationDispatchQueue.class);
    AutomationWorkflowService workflow = mock(AutomationWorkflowService.class);
    UUID runId = UUID.randomUUID();
    when(queue.claimNext()).thenReturn(Optional.of(runId), Optional.empty());
    AutomationDispatchLoop loop = new AutomationDispatchLoop(queue, workflow, 1, 250);
    try {
      loop.start();
      verify(queue, timeout(2000)).markFinished(runId);
      verify(workflow).executeRun(runId);
    } finally {
      loop.stop();
    }
  }

  @Test
  void unexpectedFailureDoesNotMarkOrRetryTheRun() {
    AutomationDispatchQueue queue = mock(AutomationDispatchQueue.class);
    AutomationWorkflowService workflow = mock(AutomationWorkflowService.class);
    UUID runId = UUID.randomUUID();
    when(queue.claimNext()).thenReturn(Optional.of(runId), Optional.empty());
    when(workflow.executeRun(runId)).thenThrow(new IllegalStateException("unknown outcome"));
    AutomationDispatchLoop loop = new AutomationDispatchLoop(queue, workflow, 1, 250);
    try {
      loop.start();
      verify(workflow, timeout(2000)).executeRun(runId);
      verify(queue, never()).markFinished(runId);
    } finally {
      loop.stop();
    }
  }
}
