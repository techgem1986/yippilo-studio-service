package com.yippilo.studio.application.social;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.EngagementRepository;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.application.social.port.PublishingAttemptRepository;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.social.port.SocialPublishingProvider;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.MediaUrl;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.PublishResult;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.PublishingMetadata;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.PublishingProviderException;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.SocialAccountCredentials;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.UploadSession;
import com.yippilo.studio.application.video.RenderQualityGate;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.domain.shared.PageResult;
import com.yippilo.studio.domain.social.ApprovalStatus;
import com.yippilo.studio.domain.social.PublishingAttempt;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.PublishingPayloadRules;
import com.yippilo.studio.domain.social.PublishingStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Publishing job lifecycle (FR-SOC-012..015, FR-AUTO-010, T054): create (draft/scheduled/approval
 * required, duplicate guard, metadata validation), approve/reject, cancel, reschedule, retry after
 * remote reconciliation, and the provider upload execution path. Every upload first checks the
 * account authorization, validates the payload, delivers an expiring media URL that is verified
 * reachable, and records an attempt; a completed upload is never re-sent.
 */
public final class PublishingJobService {

  /** Failures that are an HTTP refusal of the request, as opposed to an unknown outcome. */
  private static final Set<String> DEFINITE_REFUSALS =
      Set.of(
          "PUBLISHER_INVALID_REQUEST",
          "PUBLISHER_AUTH_FAILED",
          "PUBLISHER_RATE_LIMITED",
          "FACEBOOK_PAGE_TOKEN_UNAVAILABLE");

  /** Command to create a publishing job (scheduled or approval-gated). */
  public record CreatePublishingJobCommand(
      UUID videoProjectId,
      UUID socialAccountId,
      Instant scheduledAt,
      String caption,
      String title,
      String privacy,
      Boolean requireApproval,
      String idempotencyKey) {}

  /** Result of a publish execution attempt. */
  public record PublishOutcome(PublishingJob job, boolean published, String detail) {}

  private final PublishingJobRepository jobRepository;
  private final PublishingAttemptRepository attemptRepository;
  private final SocialAccountRepository accountRepository;
  private final VideoProjectRepository projectRepository;
  private final VideoRenderRepository renderRepository;
  private final EngagementRepository engagementRepository;
  private final SocialAccountService accountService;
  private final MediaDeliveryService mediaDeliveryService;
  private final RenderQualityGate qualityGate;
  private final com.yippilo.studio.application.video.port.QualityOverrideRepository
      qualityOverrides;
  private final List<SocialPublishingProvider> publishingProviders;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public PublishingJobService(
      PublishingJobRepository jobRepository,
      PublishingAttemptRepository attemptRepository,
      SocialAccountRepository accountRepository,
      VideoProjectRepository projectRepository,
      VideoRenderRepository renderRepository,
      EngagementRepository engagementRepository,
      SocialAccountService accountService,
      MediaDeliveryService mediaDeliveryService,
      RenderQualityGate qualityGate,
      com.yippilo.studio.application.video.port.QualityOverrideRepository qualityOverrides,
      List<SocialPublishingProvider> publishingProviders,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.jobRepository = jobRepository;
    this.attemptRepository = attemptRepository;
    this.accountRepository = accountRepository;
    this.projectRepository = projectRepository;
    this.renderRepository = renderRepository;
    this.engagementRepository = engagementRepository;
    this.accountService = accountService;
    this.mediaDeliveryService = mediaDeliveryService;
    this.qualityGate = qualityGate == null ? RenderQualityGate.reportOnly() : qualityGate;
    this.qualityOverrides = qualityOverrides;
    this.publishingProviders = publishingProviders;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public PageResult<PublishingJob> list(
      UUID actorUserId, UUID userId, String status, int page, int size) {
    SocialAccess.requireOwner(userId, actorUserId);
    String normalized = null;
    if (status != null && !status.isBlank()) {
      try {
        normalized =
            PublishingStatus.valueOf(status.trim().toUpperCase(java.util.Locale.ROOT)).name();
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation(
            "INVALID_PUBLISHING_STATUS",
            "status must be DRAFT, SCHEDULED, APPROVAL_REQUIRED, PUBLISHING, PUBLISHED, FAILED or CANCELLED.");
      }
    }
    return jobRepository.listByUser(
        userId, normalized, Math.max(0, page), Math.min(Math.max(1, size), 200));
  }

  public PublishingJob get(UUID actorUserId, UUID userId, UUID jobId) {
    SocialAccess.requireOwner(userId, actorUserId);
    return SocialAccess.requireJob(jobRepository, userId, jobId);
  }

  public List<PublishingAttempt> attempts(UUID actorUserId, UUID userId, UUID jobId) {
    SocialAccess.requireOwner(userId, actorUserId);
    SocialAccess.requireJob(jobRepository, userId, jobId);
    return attemptRepository.listByJob(jobId);
  }

  /**
   * Creates a publishing job (T054): validates the account, the video project's latest successful
   * render and platform metadata; blocks duplicate active jobs for the same project+account
   * (FR-AUTO-010); applies the approval gate (APPROVAL_REQUIRED + PENDING vs SCHEDULED +
   * NOT_REQUIRED); idempotency key replays the stored job.
   */
  public PublishingJob create(UUID actorUserId, UUID userId, CreatePublishingJobCommand command) {
    SocialAccess.requireOwner(userId, actorUserId);
    if (command.videoProjectId() == null || command.socialAccountId() == null) {
      throw ApplicationException.validation(
          "INVALID_PUBLISHING_JOB", "videoProjectId and socialAccountId are required.");
    }
    if (command.scheduledAt() == null) {
      throw ApplicationException.validation("INVALID_SCHEDULE", "scheduledAt is required.");
    }
    SocialAccount account =
        SocialAccess.requireAccount(accountRepository, userId, command.socialAccountId());
    VideoProject project =
        projectRepository
            .findById(command.videoProjectId())
            .filter(candidate -> candidate.userId().equals(userId))
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "VIDEO_PROJECT_NOT_FOUND", "Video project not found."));
    SocialPlatform platform = account.platform();
    String privacy;
    try {
      privacy = PublishingPayloadRules.normalizePrivacy(platform, command.privacy());
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_PRIVACY", exception.getMessage());
    }
    String caption = command.caption() == null ? "" : command.caption().trim();
    Optional<String> captionError = PublishingPayloadRules.validateCaption(platform, caption);
    if (captionError.isPresent()) {
      throw ApplicationException.validation("INVALID_CAPTION", captionError.get());
    }
    String title =
        command.title() == null || command.title().isBlank() ? null : command.title().trim();
    if (title != null
        && platform == SocialPlatform.YOUTUBE
        && title.length() > PublishingPayloadRules.MAX_YOUTUBE_TITLE_LENGTH) {
      throw ApplicationException.validation(
          "INVALID_TITLE",
          "YouTube titles must be at most "
              + PublishingPayloadRules.MAX_YOUTUBE_TITLE_LENGTH
              + " characters.");
    }
    ensurePublishable(project);
    if (platform == SocialPlatform.INSTAGRAM
        && !PublishingPayloadRules.instagramReelEligible(account.accountType())) {
      throw ApplicationException.validation(
          "ACCOUNT_NOT_ELIGIBLE",
          "Instagram publishing requires a professional (business/creator) account; "
              + account.accountName()
              + " is "
              + account.accountType()
              + ".");
    }
    String key =
        command.idempotencyKey() == null || command.idempotencyKey().isBlank()
            ? null
            : command.idempotencyKey().trim();
    if (key != null && key.length() > 190) {
      throw ApplicationException.validation(
          "INVALID_IDEMPOTENCY_KEY", "Idempotency key must be at most 190 characters.");
    }
    boolean requireApproval = command.requireApproval() == null || command.requireApproval();
    Instant now = clock.instant();
    UUID jobId = idGenerator.nextId();
    return transactions.inTransaction(() -> {
      if (key != null) {
        Optional<PublishingJob> replay = jobRepository.findByIdempotencyKey(key);
        if (replay.isPresent()) {
          return replay.get();
        }
      }
      Optional<PublishingJob> active =
          jobRepository.findActiveForProjectAndAccount(project.id(), account.id());
      if (active.isPresent()) {
        throw ApplicationException.conflict(
            "DUPLICATE_PUBLISHING_JOB",
            "An active publishing job for this video and account already exists ("
                + active.get().status()
                + ").");
      }
      PublishingJob job;
      try {
        job =
            new PublishingJob(
                jobId,
                userId,
                project.id(),
                account.id(),
                platform,
                command.scheduledAt(),
                requireApproval ? PublishingStatus.APPROVAL_REQUIRED : PublishingStatus.SCHEDULED,
                requireApproval ? ApprovalStatus.PENDING : ApprovalStatus.NOT_REQUIRED,
                null,
                0,
                null,
                caption,
                title,
                privacy,
                key,
                null,
                actorUserId,
                now,
                now);
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation("INVALID_PUBLISHING_JOB", exception.getMessage());
      }
      jobRepository.insert(job);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "PUBLISHING_JOB_CREATED",
              "publishing_job",
              jobId.toString(),
              Map.of(
                  "platform", platform.name(),
                  "status", job.status().name(),
                  "approvalStatus", job.approvalStatus().name())));
      return job;
    });
  }

  /**
   * Approves an APPROVAL_REQUIRED job: status SCHEDULED, approval APPROVED. Rejects any other state
   * with a conflict so approval cannot bypass the lifecycle.
   */
  public PublishingJob approve(UUID actorUserId, UUID userId, UUID jobId) {
    SocialAccess.requireOwner(userId, actorUserId);
    return transition(
        userId,
        actorUserId,
        jobId,
        "PUBLISHING_JOB_APPROVED",
        job -> {
          if (job.status() != PublishingStatus.APPROVAL_REQUIRED
              || job.approvalStatus() != ApprovalStatus.PENDING) {
            throw ApplicationException.conflict(
                "PUBLISHING_JOB_NOT_AWAITING_APPROVAL",
                "Only a job awaiting approval can be approved (current status "
                    + job.status()
                    + ").");
          }
          Instant now = clock.instant();
          return job.withApproval(ApprovalStatus.APPROVED, now)
              .withStatus(PublishingStatus.SCHEDULED, now);
        });
  }

  /** Rejects a pending approval job: approval REJECTED and the job is cancelled. */
  public PublishingJob reject(UUID actorUserId, UUID userId, UUID jobId) {
    SocialAccess.requireOwner(userId, actorUserId);
    return transition(
        userId,
        actorUserId,
        jobId,
        "PUBLISHING_JOB_REJECTED",
        job -> {
          if (job.approvalStatus() != ApprovalStatus.PENDING
              || job.status() != PublishingStatus.APPROVAL_REQUIRED) {
            throw ApplicationException.conflict(
                "PUBLISHING_JOB_NOT_AWAITING_APPROVAL",
                "Only a job awaiting approval can be rejected.");
          }
          Instant now = clock.instant();
          return job.withApproval(ApprovalStatus.REJECTED, now)
              .withStatus(PublishingStatus.CANCELLED, now);
        });
  }

  /**
   * Cancels a DRAFT/SCHEDULED/APPROVAL_REQUIRED job; published/publishing jobs cannot be cancelled.
   */
  public PublishingJob cancel(UUID actorUserId, UUID userId, UUID jobId) {
    SocialAccess.requireOwner(userId, actorUserId);
    return transition(
        userId,
        actorUserId,
        jobId,
        "PUBLISHING_JOB_CANCELLED",
        job -> {
          if (job.isTerminal() || job.status() == PublishingStatus.PUBLISHING) {
            throw ApplicationException.conflict(
                "PUBLISHING_JOB_NOT_CANCELLABLE",
                "A " + job.status().name().toLowerCase() + " job cannot be cancelled.");
          }
          return job.withStatus(PublishingStatus.CANCELLED, clock.instant());
        });
  }

  /** Reschedules a SCHEDULED/APPROVAL_REQUIRED job; rejects past/too-near schedules. */
  public PublishingJob reschedule(
      UUID actorUserId, UUID userId, UUID jobId, Instant newScheduledAt) {
    SocialAccess.requireOwner(userId, actorUserId);
    if (newScheduledAt == null) {
      throw ApplicationException.validation("INVALID_SCHEDULE", "scheduledAt is required.");
    }
    return transition(
        userId,
        actorUserId,
        jobId,
        "PUBLISHING_JOB_RESCHEDULED",
        job -> {
          if (job.status() != PublishingStatus.SCHEDULED
              && job.status() != PublishingStatus.APPROVAL_REQUIRED
              && job.status() != PublishingStatus.DRAFT) {
            throw ApplicationException.conflict(
                "PUBLISHING_JOB_NOT_RESCHEDULABLE",
                "Only a scheduled, draft or approval-required job can be rescheduled.");
          }
          return job.withSchedule(newScheduledAt, clock.instant());
        });
  }

  /**
   * Retries only when the previous attempt is known not to have uploaded. Ambiguous outcomes
   * require an owner to check the remote account and record the result first.
   */
  public PublishingJob retry(UUID actorUserId, UUID userId, UUID jobId) {
    SocialAccess.requireOwner(userId, actorUserId);
    PublishingJob job = SocialAccess.requireJob(jobRepository, userId, jobId);
    if (job.status() != PublishingStatus.FAILED) {
      throw ApplicationException.conflict(
          "PUBLISHING_JOB_NOT_RETRYABLE", "Only a failed publishing job can be retried.");
    }
    if (job.externalPostId() != null && !job.externalPostId().isBlank()) {
      return transition(
          userId,
          actorUserId,
          jobId,
          "PUBLISHING_JOB_RECONCILED",
          current -> {
            requireFailed(current);
            if (current.externalPostId() == null) {
              throw ApplicationException.conflict("PUBLISHING_OUTCOME_UNCERTAIN", "The post ID is no longer available.");
            }
            return current.published(current.externalPostId(), clock.instant());
          });
    }
    SocialAccount account =
        SocialAccess.requireAccount(accountRepository, userId, job.socialAccountId());
    accountService.ensureUsable(account);
    ensurePublishable(requireProject(userId, job.videoProjectId()));
    return transition(
        userId,
        actorUserId,
        jobId,
        "PUBLISHING_JOB_RETRIED",
        current -> {
          requireFailed(current);
          String outcome = jobRepository.uploadOutcome(jobId).orElse("");
          if (!outcome.equals("PRE_UPLOAD") && !outcome.equals("NOT_PUBLISHED")) {
            throw ApplicationException.conflict(
                "PUBLISHING_OUTCOME_UNCERTAIN",
                "Check the social account and reconcile the upload outcome before retrying.");
          }
          Instant now = clock.instant();
          PublishingJob reset =
              new PublishingJob(
                  current.id(),
                  current.userId(),
                  current.videoProjectId(),
                  current.socialAccountId(),
                  current.platform(),
                  now,
                  PublishingStatus.SCHEDULED,
                  current.approvalStatus(),
                  current.externalPostId(),
                  current.retryCount() + 1,
                  null,
                  current.caption(),
                  current.title(),
                  current.privacy(),
                  current.idempotencyKey(),
                  current.publishedAt(),
                  current.createdBy(),
                  current.createdAt(),
                  now);
          return reset;
        });
  }

  /** Records an owner-verified remote result without automatically uploading again. */
  public PublishingJob reconcileUpload(
      UUID actorUserId, UUID userId, UUID jobId, boolean published, String externalPostId, String reason) {
    SocialAccess.requireOwner(userId, actorUserId);
    if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
      throw ApplicationException.validation("INVALID_RECONCILIATION_REASON", "A reason of at most 500 characters is required.");
    }
    if (published && (externalPostId == null || externalPostId.isBlank() || externalPostId.trim().length() > 200)) {
      throw ApplicationException.validation("INVALID_EXTERNAL_POST_ID", "A published post ID of at most 200 characters is required.");
    }
    return transactions.inTransaction(() -> {
      PublishingJob current =
          jobRepository.findByIdForUpdate(jobId)
              .filter(job -> job.userId().equals(userId))
              .orElseThrow(() -> ApplicationException.notFound("PUBLISHING_JOB_NOT_FOUND", "Publishing job not found."));
      requireFailed(current);
      if (published) {
        if (current.externalPostId() != null
            && !current.externalPostId().isBlank()
            && !current.externalPostId().equals(externalPostId.trim())) {
          throw ApplicationException.conflict(
              "PUBLISHING_ALREADY_HAS_POST", "A different post ID is already recorded.");
        }
        current = current.published(externalPostId.trim(), clock.instant());
        jobRepository.update(current);
      } else {
        if (current.externalPostId() != null) {
          throw ApplicationException.conflict("PUBLISHING_ALREADY_HAS_POST", "A post ID is already recorded.");
        }
        jobRepository.updateUploadOutcome(jobId, "NOT_PUBLISHED");
      }
      auditPort.record(new AuditEntry(userId, actorUserId, "PUBLISHING_OUTCOME_CONFIRMED",
          "publishing_job", jobId.toString(),
          Map.of("published", published, "reason", reason.trim(),
              "externalPostId", published ? externalPostId.trim() : "")));
      return current;
    });
  }

  private static void requireFailed(PublishingJob job) {
    if (job.status() != PublishingStatus.FAILED) {
      throw ApplicationException.conflict("PUBLISHING_JOB_NOT_RETRYABLE", "Only a failed publishing job can be retried or reconciled.");
    }
  }

  /**
   * Publishes all SCHEDULED jobs whose scheduled time has arrived (scheduler/worker entry point).
   */
  public List<PublishOutcome> publishDue() {
    mediaDeliveryService.purgeStale();
    List<PublishOutcome> outcomes = new ArrayList<>();
    for (PublishingJob job : jobRepository.listDue(clock.instant())) {
      try {
        outcomes.add(publishJob(job.id()));
      } catch (RuntimeException exception) {
        // publishJob records failures on the job itself; unexpected errors leave the job FAILED.
        outcomes.add(
            new PublishOutcome(
                jobRepository.findById(job.id()).orElse(job),
                false,
                exception.getMessage() == null ? "PUBLISH_FAILED" : exception.getMessage()));
      }
    }
    return outcomes;
  }

  /**
   * Publishes one job: claims it (SCHEDULED → PUBLISHING under a row lock), validates account and
   * media, delivers a reachable expiring URL, uploads through the platform adapter and records the
   * attempt outcome. Failures are recorded on the job (FAILED + lastError) and the attempt history.
   */
  public PublishOutcome publishJob(UUID jobId) {
    PublishingJob claimed = claimForPublishing(jobId);
    if (claimed == null) {
      PublishingJob current =
          jobRepository
              .findById(jobId)
              .orElseThrow(() ->
                  ApplicationException.notFound(
                      "PUBLISHING_JOB_NOT_FOUND", "Publishing job not found."));
      return new PublishOutcome(
          current,
          current.status() == PublishingStatus.PUBLISHED,
          "Job is not publishable in status " + current.status() + ".");
    }
    Instant startedAt = clock.instant();
    int attemptNumber = jobRepository.maxAttemptNumber(jobId) + 1;
    UUID attemptId = idGenerator.nextId();
    attemptRepository.insert(
        new PublishingAttempt(
            attemptId,
            jobId,
            attemptNumber,
            "STARTED",
            null,
            "Publishing via " + claimed.platform(),
            startedAt,
            null));
    MediaDeliveryPort.DeliveredMedia delivered = null;
    try {
      SocialAccount account =
          accountRepository
              .findById(claimed.socialAccountId())
              .orElseThrow(() ->
                  ApplicationException.notFound(
                      "SOCIAL_ACCOUNT_NOT_FOUND", "Social account not found."));
      SocialAccount usable = accountService.ensureUsable(account);
      VideoProject project = requireProject(claimed.userId(), claimed.videoProjectId());
      VideoRender render = ensurePublishable(project);
      String token = accountService.accessToken(usable);
      SocialPublishingProvider provider = providerFor(usable.platform());
      PublishingMetadata metadata =
          new PublishingMetadata(
              claimed.title() == null ? project.title() : claimed.title(),
              claimed.caption(),
              claimed.privacy(),
              List.of(),
              project.aspectRatio().value().equals("9:16"));
      provider.validateMetadata(metadata);
      delivered =
          mediaDeliveryService.deliverReachable(
              render.outputObjectKey(), "video/mp4", claimed.platform());
      MediaUrl mediaUrl =
          new MediaUrl(
              delivered.url(),
              "video/mp4",
              render.outputSizeBytes() == null ? 0L : render.outputSizeBytes(),
              delivered.expiresAt());
      SocialAccountCredentials credentials =
          new SocialAccountCredentials(
              token, accountService.refreshTokenValue(usable), usable.externalAccountId());
      transactions.inTransaction(() -> {
        PublishingJob current = jobRepository.findByIdForUpdate(jobId).orElseThrow();
        if (current.status() != PublishingStatus.PUBLISHING) {
          throw ApplicationException.conflict("PUBLISHING_JOB_NOT_ACTIVE", "The publishing job is no longer active.");
        }
        jobRepository.updateUploadOutcome(jobId, "UPLOAD_STARTED");
      });
      UploadSession session = provider.beginUpload(credentials, metadata);
      PublishResult result = provider.upload(credentials, session, metadata, mediaUrl);
      if (result.mediaStillNeeded()) {
        // The platform may still be downloading it; the stale purge removes it later.
        delivered = null;
      }
      PublishingJob published =
          transition(
              claimed.userId(),
              claimed.createdBy(),
              jobId,
              "PUBLISHING_JOB_PUBLISHED",
              current -> current.published(result.externalPostId(), clock.instant()));
      attemptRepository.complete(
          attemptId, "SUCCEEDED", result.externalPostId(), result.detail(), clock.instant());
      return new PublishOutcome(published, true, result.detail());
    } catch (PublishingProviderException exception) {
      String reason = exception.failureCode() + ": " + exception.getMessage();
      if (DEFINITE_REFUSALS.contains(exception.failureCode())) {
        // The platform refused the request, so nothing was posted and a retry is safe.
        transactions.inTransaction(
            () -> jobRepository.updateUploadOutcome(jobId, "NOT_PUBLISHED"));
      }
      if (exception.authenticationFailure()) {
        accountRepository
            .findById(claimed.socialAccountId())
            .ifPresent(account -> accountService.markAuthFailure(account, exception.getMessage()));
      }
      return failPublish(claimed, attemptId, reason);
    } catch (ApplicationException exception) {
      return failPublish(claimed, attemptId, exception.code() + ": " + exception.getMessage());
    } catch (RuntimeException exception) {
      String detail = exception.getMessage() == null ? "unknown error" : exception.getMessage();
      return failPublish(claimed, attemptId, "PUBLISH_UNEXPECTED: " + detail);
    } finally {
      if (delivered != null) {
        try {
          mediaDeliveryService.revoke(delivered);
        } catch (RuntimeException ignored) {
          // Temporary access expires on its own; revocation is best effort.
        }
      }
    }
  }

  /** Loads a job under a row lock and transitions it to PUBLISHING if it is due and SCHEDULED. */
  private PublishingJob claimForPublishing(UUID jobId) {
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      PublishingJob locked = jobRepository.findByIdForUpdate(jobId).orElse(null);
      if (locked == null || locked.status() != PublishingStatus.SCHEDULED) {
        return null;
      }
      if (locked.scheduledAt().isAfter(now)) {
        return null;
      }
      String outcome = jobRepository.uploadOutcome(jobId).orElse("");
      if ("UPLOAD_STARTED".equals(outcome)
          || (outcome.isEmpty() && !attemptRepository.listByJob(jobId).isEmpty())
          || (locked.externalPostId() != null && !locked.externalPostId().isBlank())) {
        jobRepository.update(locked.failed(
            "PUBLISHING_OUTCOME_UNCERTAIN: Check the social account before retrying.", now));
        return null;
      }
      PublishingJob publishing = locked.withStatus(PublishingStatus.PUBLISHING, now);
      jobRepository.update(publishing);
      jobRepository.updateUploadOutcome(jobId, "PRE_UPLOAD");
      return publishing;
    });
  }

  private PublishingJob transition(
      UUID userId,
      UUID actorUserId,
      UUID jobId,
      String action,
      java.util.function.UnaryOperator<PublishingJob> mutator) {
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      PublishingJob locked =
          jobRepository
              .findByIdForUpdate(jobId)
              .filter(candidate -> candidate.userId().equals(userId))
              .orElseThrow(() ->
                  ApplicationException.notFound(
                      "PUBLISHING_JOB_NOT_FOUND", "Publishing job not found."));
      PublishingJob updated = mutator.apply(locked);
      jobRepository.update(updated);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              action,
              "publishing_job",
              jobId.toString(),
              Map.of(
                  "status", updated.status().name(),
                  "approvalStatus", updated.approvalStatus().name(),
                  "externalPostId",
                      updated.externalPostId() == null ? "" : updated.externalPostId())));
      return updated;
    });
  }

  private PublishOutcome failPublish(PublishingJob claimed, UUID attemptId, String reason) {
    String bounded = reason == null ? "PUBLISH_FAILED" : reason;
    if (bounded.length() > 500) {
      bounded = bounded.substring(0, 500);
    }
    String finalReason = bounded;
    PublishingJob failed =
        transition(
            claimed.userId(),
            claimed.createdBy(),
            claimed.id(),
            "PUBLISHING_JOB_FAILED",
            current -> current.failed(finalReason, clock.instant()));
    attemptRepository.complete(attemptId, "FAILED", null, finalReason, clock.instant());
    return new PublishOutcome(failed, false, finalReason);
  }

  private SocialPublishingProvider providerFor(SocialPlatform platform) {
    return publishingProviders.stream()
        .filter(provider -> provider.platform() == platform)
        .findFirst()
        .orElseThrow(() ->
            ApplicationException.serviceUnavailable(
                "PUBLISHING_PROVIDER_NOT_CONFIGURED",
                "No publishing adapter is configured for " + platform.wire() + "."));
  }

  private VideoProject requireProject(UUID userId, UUID projectId) {
    return projectRepository
        .findById(projectId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() ->
            ApplicationException.notFound("VIDEO_PROJECT_NOT_FOUND", "Video project not found."));
  }

  /** Ensures the project has a successful render output that can be uploaded. */
  private VideoRender ensurePublishable(VideoProject project) {
    VideoRender render =
        renderRepository
            .findLatestSucceeded(project.id())
            .orElseThrow(() ->
                ApplicationException.conflict(
                    "VIDEO_NOT_RENDERED",
                    "Render the video successfully before scheduling it for publishing."));
    if (render.outputObjectKey() == null || render.outputObjectKey().isBlank()) {
      throw ApplicationException.conflict(
          "VIDEO_NOT_RENDERED", "The latest successful render has no output object to publish.");
    }
    // A successful render is not proof of quality approval: the quality report stored on exactly
    // this render is what authorizes (or holds) the upload, at job creation and again immediately
    // before the upload (REQ-VQ-09).
    RenderQualityGate.Decision gate = qualityGate.check(render);
    if (gate.holding()) {
      auditPort.record(
          new AuditEntry(
              project.userId(),
              null,
              gate.allowed()
                  ? "PUBLISHING_QUALITY_GATE_OBSERVED"
                  : "PUBLISHING_QUALITY_GATE_BLOCKED",
              "video_render",
              render.id().toString(),
              Map.of(
                  "code", gate.code(),
                  "detail", gate.detail(),
                  "mode", qualityGate.mode().name())));
    }
    if (!gate.allowed()) {
      // An audited, owner-authorized override of exactly this render authorizes the upload — the
      // codes it overrode stay on the record, so a held video is never reported as having passed
      // (P3.3, REQ-VQ-09).
      com.yippilo.studio.domain.video.QualityOverride override =
          qualityOverrides == null
              ? null
              : qualityOverrides.findByRenderId(render.id()).orElse(null);
      if (override != null) {
        auditPort.record(
            new AuditEntry(
                project.userId(),
                override.createdBy(),
                "PUBLISHING_QUALITY_GATE_OVERRIDDEN",
                "video_render",
                render.id().toString(),
                Map.of(
                    "code", gate.code(),
                    "mode", qualityGate.mode().name(),
                    "blockingCodes", override.blockingCodes(),
                    "reason", override.reason())));
        return render;
      }
      throw ApplicationException.conflict(
          gate.code(),
          gate.detail() + " Review the video and re-render before it is published again.");
    }
    return render;
  }

}
