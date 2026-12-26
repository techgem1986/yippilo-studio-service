package com.yippilo.studio.api.jobs;

import static com.yippilo.studio.api.jobs.JobDtos.JobPageResponse;
import static com.yippilo.studio.api.jobs.JobDtos.JobResponse;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.jobs.JobStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Workspace-scoped background job status endpoints (SRS §7.5). */
@RestController
@RequestMapping("/api/v1/jobs")
@Tag(name = "Jobs")
public class JobController {

  private static final int MAX_PAGE_SIZE = 200;
  private static final long EVENT_TIMEOUT_MS = 30_000L;
  private static final long EVENT_POLL_INTERVAL_MS = 250L;

  private final JobService jobService;
  private final WorkspaceContextResolver contextResolver;
  private final Executor jobEventExecutor;

  public JobController(
      JobService jobService,
      WorkspaceContextResolver contextResolver,
      @Qualifier("jobEventExecutor") Executor jobEventExecutor) {
    this.jobService = jobService;
    this.contextResolver = contextResolver;
    this.jobEventExecutor = jobEventExecutor;
  }

  @GetMapping
  @Operation(summary = "List background jobs with status and progress")
  public JobPageResponse list(
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String type,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    int safePage = Math.max(0, page);
    int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
    return JobPageResponse.from(
        jobService.list(context.workspaceId(), status, type, safePage, safeSize));
  }

  @GetMapping("/{jobId}")
  @Operation(summary = "Job status")
  public JobResponse get(
      @PathVariable UUID jobId, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return JobResponse.from(jobService.get(context.workspaceId(), jobId));
  }

  @GetMapping(path = "/{jobId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  @Operation(summary = "Server-sent job progress events (streams until the job is terminal)")
  public SseEmitter events(
      @PathVariable UUID jobId, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    jobService.get(context.workspaceId(), jobId);
    SseEmitter emitter = new SseEmitter(EVENT_TIMEOUT_MS);
    jobEventExecutor.execute(() -> streamJob(emitter, context.workspaceId(), jobId));
    return emitter;
  }

  private void streamJob(SseEmitter emitter, UUID workspaceId, UUID jobId) {
    long deadline = System.currentTimeMillis() + EVENT_TIMEOUT_MS;
    try {
      while (System.currentTimeMillis() < deadline) {
        BackgroundJob job = jobService.get(workspaceId, jobId);
        emitter.send(
            SseEmitter.event()
                .name("job")
                .id(job.id().toString())
                .data(JobResponse.from(job), MediaType.APPLICATION_JSON));
        if (job.status() == JobStatus.SUCCEEDED
            || job.status() == JobStatus.FAILED
            || job.status() == JobStatus.CANCELLED) {
          emitter.complete();
          return;
        }
        Thread.sleep(EVENT_POLL_INTERVAL_MS);
      }
      emitter.complete();
    } catch (IOException | IllegalStateException exception) {
      emitter.completeWithError(exception);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      emitter.complete();
    } catch (RuntimeException exception) {
      emitter.complete();
    }
  }
}
