package com.yippilo.studio.adapters.automation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yippilo.studio.application.automation.AutomationWorkflowService;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * A manual run must not execute on the caller's thread: the API request returns at once and the
 * workflow reports through the run row, which is what makes the trigger immune to a proxy's 504.
 */
class ThreadPoolAutomationRunDispatcherTest {

  @Test
  void runsTheWorkflowOffTheCallersThread() throws Exception {
    AutomationWorkflowService workflowService = mock(AutomationWorkflowService.class);
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              started.countDown();
              release.await(5, TimeUnit.SECONDS);
              return null;
            })
        .when(workflowService)
        .executeRun(any());
    ThreadPoolAutomationRunDispatcher dispatcher =
        new ThreadPoolAutomationRunDispatcher(workflowService, 1);
    try {
      UUID runId = UUID.randomUUID();

      dispatcher.dispatch(runId);

      // dispatch returned while the workflow is still blocked, on a dispatcher thread.
      assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
      release.countDown();
      verify(workflowService, timeout(5000)).executeRun(runId);
    } finally {
      dispatcher.destroy();
    }
  }

  @Test
  void rejectsADispatchWhenTheRunQueueIsFull() throws Exception {
    AutomationWorkflowService workflowService = mock(AutomationWorkflowService.class);
    CountDownLatch blocking = new CountDownLatch(1);
    CountDownLatch started = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              started.countDown();
              try {
                blocking.await(5, TimeUnit.SECONDS);
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
              }
              return null;
            })
        .when(workflowService)
        .executeRun(any());
    ThreadPoolAutomationRunDispatcher dispatcher =
        new ThreadPoolAutomationRunDispatcher(workflowService, 1);
    try {
      dispatcher.dispatch(UUID.randomUUID());
      assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
      for (int queued = 0; queued < ThreadPoolAutomationRunDispatcher.QUEUE_CAPACITY; queued++) {
        dispatcher.dispatch(UUID.randomUUID());
      }

      assertThatThrownBy(() -> dispatcher.dispatch(UUID.randomUUID()))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("queue is full");
      verify(workflowService, times(1)).executeRun(any());
    } finally {
      blocking.countDown();
      dispatcher.destroy();
    }
  }
}
