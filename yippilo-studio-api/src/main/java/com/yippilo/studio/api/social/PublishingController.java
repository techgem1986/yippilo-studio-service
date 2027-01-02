package com.yippilo.studio.api.social;

import static com.yippilo.studio.api.social.PublishingDtos.CreatePublishingJobRequest;
import static com.yippilo.studio.api.social.PublishingDtos.PublishingAttemptResponse;
import static com.yippilo.studio.api.social.PublishingDtos.PublishingJobDetailResponse;
import static com.yippilo.studio.api.social.PublishingDtos.PublishingJobPageResponse;
import static com.yippilo.studio.api.social.PublishingDtos.PublishingJobResponse;
import static com.yippilo.studio.api.social.PublishingDtos.RescheduleRequest;
import static com.yippilo.studio.api.social.PublishingDtos.ReconcileUploadRequest;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.social.PublishingJobService;
import com.yippilo.studio.application.social.PublishingJobService.CreatePublishingJobCommand;
import com.yippilo.studio.domain.social.PublishingJob;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Publishing job lifecycle endpoints (FR-SOC-012..015, FR-AUTO-010). */
@RestController
@RequestMapping("/api/v1/publishing/jobs")
@Tag(name = "Publishing")
public class PublishingController {

  private final PublishingJobService jobService;
  private final UserContextResolver contextResolver;

  public PublishingController(
      PublishingJobService jobService, UserContextResolver contextResolver) {
    this.jobService = jobService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List publishing jobs for calendar/history")
  public PublishingJobPageResponse list(
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return PublishingJobPageResponse.from(
        jobService.list(context.userId(), context.userId(), status, page, size));
  }

  @PostMapping
  @Operation(summary = "Schedule or draft a publish; duplicates rejected")
  public ResponseEntity<PublishingJobResponse> create(
      @Valid @RequestBody CreatePublishingJobRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    PublishingJob job =
        jobService.create(
            context.userId(),
            context.userId(),
            new CreatePublishingJobCommand(
                body.videoProjectId(),
                body.socialAccountId(),
                body.scheduledAt(),
                body.caption(),
                body.title(),
                body.privacy(),
                body.requireApproval(),
                body.idempotencyKey()));
    return ResponseEntity.created(URI.create("/api/v1/publishing/jobs/" + job.id()))
        .body(PublishingJobResponse.from(job));
  }

  @GetMapping("/{id}")
  @Operation(summary = "Job with attempts and external post ID")
  public PublishingJobDetailResponse get(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return new PublishingJobDetailResponse(
        PublishingJobResponse.from(jobService.get(context.userId(), context.userId(), id)),
        jobService.attempts(context.userId(), context.userId(), id).stream()
            .map(PublishingAttemptResponse::from)
            .toList());
  }

  @PostMapping("/{id}/approve")
  @Operation(summary = "Approve a pending publishing job")
  public PublishingJobResponse approve(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return PublishingJobResponse.from(jobService.approve(context.userId(), context.userId(), id));
  }

  @PostMapping("/{id}/reject")
  @Operation(summary = "Reject a pending publishing job")
  public PublishingJobResponse reject(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return PublishingJobResponse.from(jobService.reject(context.userId(), context.userId(), id));
  }

  @PostMapping("/{id}/cancel")
  @Operation(summary = "Cancel a scheduled job")
  public PublishingJobResponse cancel(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return PublishingJobResponse.from(jobService.cancel(context.userId(), context.userId(), id));
  }

  @PostMapping("/{id}/reschedule")
  @Operation(summary = "Reschedule a job from the calendar")
  public PublishingJobResponse reschedule(
      @PathVariable UUID id,
      @Valid @RequestBody RescheduleRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return PublishingJobResponse.from(
        jobService.reschedule(context.userId(), context.userId(), id, body.scheduledAt()));
  }

  @PostMapping("/{id}/retry")
  @Operation(summary = "Reconcile remote state then retry an eligible failure")
  public PublishingJobResponse retry(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return PublishingJobResponse.from(jobService.retry(context.userId(), context.userId(), id));
  }

  @PostMapping("/{id}/reconcile")
  @Operation(summary = "Record an owner-verified publishing outcome")
  public PublishingJobResponse reconcile(
      @PathVariable UUID id,
      @Valid @RequestBody ReconcileUploadRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return PublishingJobResponse.from(jobService.reconcileUpload(
        context.userId(), context.userId(), id, body.published(), body.externalPostId(), body.reason()));
  }

  /**
   * Immediate publish run for a scheduled job (used by tests/operators; due jobs are published by
   * the scheduler).
   */
  @PostMapping("/{id}/run")
  @Operation(summary = "Publish a scheduled job now (scheduler/worker entry point)")
  public PublishingJobResponse run(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    jobService.get(context.userId(), context.userId(), id);
    return PublishingJobResponse.from(jobService.publishJob(id).job());
  }
}
