package com.yippilo.studio.api.jobs;

import static com.yippilo.studio.api.jobs.JobDtos.JobPageResponse;
import static com.yippilo.studio.api.jobs.JobDtos.JobResponse;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.jobs.JobService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Workspace-scoped background job status endpoints (SRS §7.5). */
@RestController
@RequestMapping("/api/v1/jobs")
@Tag(name = "Jobs")
public class JobController {

  private static final int MAX_PAGE_SIZE = 200;

  private final JobService jobService;
  private final WorkspaceContextResolver contextResolver;

  public JobController(JobService jobService, WorkspaceContextResolver contextResolver) {
    this.jobService = jobService;
    this.contextResolver = contextResolver;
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
}
