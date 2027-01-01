package com.yippilo.studio.application.video;

import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.jobs.port.BackgroundJobRepository;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.video.port.RenderJobPublisher;
import com.yippilo.studio.application.video.port.RenderJobPublisher.RenderMessage;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.application.video.port.VideoSceneRepository;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import com.yippilo.studio.domain.video.RenderQuality;
import com.yippilo.studio.domain.video.RenderStatus;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoScene;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Render queueing, retry and output access (FR-VID-011/012/015/016). A render request claims a
 * durable job under an idempotency key derived from the manifest revision and quality, creates an
 * immutable render attempt and publishes a {@link RenderMessage} for the worker. Retries create a
 * new attempt (earlier attempts stay in history) and never overwrite a successful output. Startup
 * reconciliation fails render attempts whose jobs were abandoned.
 */
public final class VideoRenderService {

  public static final String RENDER_JOB_TYPE = "VIDEO_RENDER";
  public static final String RENDER_QUEUE = "video-render";

  /** Queue a render request (quality/idempotency key optional). */
  public record RenderCommand(String quality, String idempotencyKey) {}

  /** Streamable output descriptor for the latest successful render. */
  public record RenderStream(
      String objectKey, String contentType, long sizeBytes, String fileName) {}

  private final VideoProjectRepository projectRepository;
  private final VideoSceneRepository sceneRepository;
  private final VideoRenderRepository renderRepository;
  private final BackgroundJobRepository backgroundJobRepository;
  private final MediaAssetRepository assetRepository;
  private final JobService jobService;
  private final RenderJobPublisher renderJobPublisher;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public VideoRenderService(
      VideoProjectRepository projectRepository,
      VideoSceneRepository sceneRepository,
      VideoRenderRepository renderRepository,
      BackgroundJobRepository backgroundJobRepository,
      MediaAssetRepository assetRepository,
      JobService jobService,
      RenderJobPublisher renderJobPublisher,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.projectRepository = projectRepository;
    this.sceneRepository = sceneRepository;
    this.renderRepository = renderRepository;
    this.backgroundJobRepository = backgroundJobRepository;
    this.assetRepository = assetRepository;
    this.jobService = jobService;
    this.renderJobPublisher = renderJobPublisher;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  /** Validates the manifest and queues a render job (idempotent per revision/quality or key). */
  public BackgroundJob requestRender(
      UUID actorUserId, UUID userId, UUID projectId, RenderCommand command) {
    VideoAccess.requireOwner(userId, actorUserId);
    VideoProject project = VideoAccess.requireProject(projectRepository, userId, projectId);
    List<VideoScene> scenes = sceneRepository.listByProject(projectId);
    VideoManifestSupport.requireRenderable(assetRepository, project, scenes);
    RenderQuality quality = parseQuality(command == null ? null : command.quality());
    String key = command == null ? null : normalizeKey(command.idempotencyKey());
    if (key == null) {
      key = "render:" + projectId + ":rev" + project.manifestRevision() + ":" + quality.name();
    }
    UUID renderId = idGenerator.nextId();
    JobService.JobClaim claim = claimRenderJob(userId, actorUserId, renderId, key);
    if (claim.replayed()) {
      return claim.job();
    }
    UUID previousAttempt =
        renderRepository.findLatestByJobId(claim.job().id()).map(VideoRender::id).orElse(null);
    enqueueAttempt(actorUserId, userId, projectId, claim.job(), renderId, quality, previousAttempt);
    return jobService.progress(claim.job().id(), 5, "Queued for rendering");
  }

  /**
   * Latest successful render attempt of a project together with the quality report stored on it.
   * The automation workflow reads it after the render finishes so an automatic publish is only
   * created for a render whose own report passed (REQ-VQ-09).
   */
  public VideoRender latestSuccessfulRender(UUID actorUserId, UUID userId, UUID projectId) {
    VideoAccess.requireOwner(userId, actorUserId);
    VideoProject project = VideoAccess.requireProject(projectRepository, userId, projectId);
    return renderRepository.findLatestSucceeded(project.id()).orElse(null);
  }

  /**
   * Retries a failed render as a new attempt; requires the failed render to belong to the project.
   */
  public BackgroundJob retryRender(UUID actorUserId, UUID userId, UUID projectId, UUID renderId) {
    VideoAccess.requireOwner(userId, actorUserId);
    VideoProject project = VideoAccess.requireProject(projectRepository, userId, projectId);
    VideoRender failed = VideoAccess.requireRender(renderRepository, projectId, renderId);
    if (failed.status() != RenderStatus.FAILED) {
      throw ApplicationException.conflict(
          "RENDER_NOT_RETRYABLE", "Only failed renders can be retried.");
    }
    List<VideoScene> scenes = sceneRepository.listByProject(projectId);
    VideoManifestSupport.requireRenderable(assetRepository, project, scenes);
    String key = "render-retry:" + projectId + ":" + renderId;
    UUID newRenderId = idGenerator.nextId();
    JobService.JobClaim claim = claimRenderJob(userId, actorUserId, newRenderId, key);
    if (claim.replayed()) {
      return claim.job();
    }
    UUID previousAttempt =
        renderRepository.findLatestByJobId(claim.job().id()).map(VideoRender::id).orElse(renderId);
    enqueueAttempt(
        actorUserId,
        userId,
        projectId,
        claim.job(),
        newRenderId,
        failed.quality(),
        previousAttempt);
    return jobService.progress(claim.job().id(), 5, "Queued for retry");
  }

  private JobService.JobClaim claimRenderJob(
      UUID userId, UUID actorUserId, UUID renderId, String idempotencyKey) {
    return jobService.claim(
        new JobService.JobStartCommand(
            userId, actorUserId, RENDER_JOB_TYPE, RENDER_QUEUE, renderId, idempotencyKey));
  }

  private void enqueueAttempt(
      UUID actorUserId,
      UUID userId,
      UUID projectId,
      BackgroundJob job,
      UUID renderId,
      RenderQuality quality,
      UUID retriedFromRenderId) {
    Instant now = clock.instant();
    try {
      transactions.inTransaction(() -> {
        VideoProject project =
            projectRepository
                .findByIdForUpdate(projectId)
                .filter(candidate -> candidate.userId().equals(userId))
                .orElseThrow(() ->
                    ApplicationException.notFound(
                        "VIDEO_PROJECT_NOT_FOUND", "Video project not found."));
        int version = renderRepository.maxVersion(projectId) + 1;
        VideoRender render;
        try {
          render =
              new VideoRender(
                  renderId,
                  projectId,
                  userId,
                  version,
                  RenderStatus.QUEUED,
                  project.manifestRevision(),
                  quality,
                  project.aspectRatio(),
                  project.resolution(),
                  project.fps(),
                  VideoRender.RENDERER_FFMPEG,
                  job.id(),
                  retriedFromRenderId,
                  null,
                  null,
                  null,
                  null,
                  null,
                  null,
                  null,
                  null,
                  actorUserId,
                  now);
        } catch (IllegalArgumentException exception) {
          throw ApplicationException.validation("INVALID_RENDER", exception.getMessage());
        }
        renderRepository.insert(render);
        if (job.entityId() == null || !job.entityId().equals(renderId)) {
          jobService.reassignEntity(job.id(), renderId);
        }
        projectRepository.update(project.withStatus(VideoProductionStatus.RENDER_QUEUED, now));
        auditPort.record(
            new AuditEntry(
                userId,
                actorUserId,
                "VIDEO_RENDER_QUEUED",
                "video_render",
                renderId.toString(),
                Map.of(
                    "projectId", projectId.toString(),
                    "version", version,
                    "quality", quality.name(),
                    "manifestRevision", project.manifestRevision())));
        return render;
      });
    } catch (RuntimeException exception) {
      jobService.fail(job.id(), "RENDER_QUEUE_FAILED");
      throw exception;
    }
    try {
      renderJobPublisher.publish(new RenderMessage(job.id(), renderId, projectId, userId));
    } catch (RuntimeException exception) {
      failQueuedRender(renderId, job.id(), "RENDER_QUEUE_UNAVAILABLE", now);
      throw ApplicationException.serviceUnavailable(
          "RENDER_QUEUE_UNAVAILABLE", "The render queue is unavailable; try again.");
    }
  }

  private void failQueuedRender(UUID renderId, UUID jobId, String code, Instant now) {
    transactions.inTransaction(() -> {
      renderRepository
          .findByIdForUpdate(renderId)
          .ifPresent(render -> {
            if (render.status().isTerminal()) {
              return;
            }
            renderRepository.update(render.failed(code, now));
            projectRepository
                .findByIdForUpdate(render.projectId())
                .ifPresent(project -> {
                  if (project.productionStatus() == VideoProductionStatus.RENDER_QUEUED
                      || project.productionStatus() == VideoProductionStatus.RENDERING) {
                    projectRepository.update(project.withStatus(VideoProductionStatus.FAILED, now));
                  }
                });
          });
    });
    jobService.fail(jobId, code);
  }

  /** Latest successful MP4 for preview/download (user-scoped, 404 before READY). */
  public RenderStream latestVideo(UUID actorUserId, UUID userId, UUID projectId) {
    VideoAccess.requireOwner(userId, actorUserId);
    VideoProject project = VideoAccess.requireProject(projectRepository, userId, projectId);
    VideoRender render =
        renderRepository
            .findLatestSucceeded(project.id())
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "RENDER_NOT_READY", "No successful render is available yet."));
    if (render.outputObjectKey() == null || render.outputObjectKey().isBlank()) {
      throw ApplicationException.notFound(
          "RENDER_NOT_READY", "No successful render output is available yet.");
    }
    String contentType =
        render.outputContentType() == null || render.outputContentType().isBlank()
            ? "video/mp4"
            : render.outputContentType();
    long sizeBytes = render.outputSizeBytes() == null ? -1L : render.outputSizeBytes();
    return new RenderStream(
        render.outputObjectKey(),
        contentType,
        sizeBytes,
        safeFileName(project.title()) + "-v" + render.version() + ".mp4");
  }

  /** Latest successful render thumbnail (FR-VID-015 preview support). */
  public RenderStream latestThumbnail(UUID actorUserId, UUID userId, UUID projectId) {
    VideoAccess.requireOwner(userId, actorUserId);
    VideoProject project = VideoAccess.requireProject(projectRepository, userId, projectId);
    VideoRender render =
        renderRepository
            .findLatestSucceeded(project.id())
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "RENDER_NOT_READY", "No successful render is available yet."));
    if (render.thumbnailObjectKey() == null || render.thumbnailObjectKey().isBlank()) {
      throw ApplicationException.notFound(
          "THUMBNAIL_NOT_AVAILABLE", "No render thumbnail is available yet.");
    }
    return new RenderStream(
        render.thumbnailObjectKey(),
        "image/jpeg",
        -1L,
        safeFileName(project.title()) + "-v" + render.version() + "-thumb.jpg");
  }

  /**
   * Reconciliation after a crash/restart (T046): render attempts left QUEUED/RUNNING whose durable
   * job failed, was cancelled or disappeared are marked FAILED with the job error and the project
   * moves to FAILED so the user can retry. Returns the number of reconciled attempts.
   */
  public int reconcileUnfinishedRenders() {
    int reconciled = 0;
    for (VideoRender candidate : renderRepository.listUnfinished()) {
      String failure = abandonedReason(candidate);
      if (failure == null) {
        continue;
      }
      Instant now = clock.instant();
      boolean[] changed = {false};
      transactions.inTransaction(() -> {
        VideoRender locked = renderRepository.findByIdForUpdate(candidate.id()).orElse(null);
        if (locked == null || locked.status().isTerminal()) {
          return;
        }
        renderRepository.update(locked.failed(failure, now));
        projectRepository
            .findByIdForUpdate(locked.projectId())
            .ifPresent(project -> {
              if (project.productionStatus() == VideoProductionStatus.RENDER_QUEUED
                  || project.productionStatus() == VideoProductionStatus.RENDERING) {
                projectRepository.update(project.withStatus(VideoProductionStatus.FAILED, now));
              }
            });
        changed[0] = true;
      });
      if (changed[0]) {
        reconciled++;
      }
    }
    return reconciled;
  }

  private String abandonedReason(VideoRender render) {
    if (render.jobId() == null) {
      return "JOB_MISSING";
    }
    Optional<BackgroundJob> job = backgroundJobRepository.findById(render.jobId());
    if (job.isEmpty()) {
      return "JOB_MISSING";
    }
    return switch (job.get().status()) {
      case FAILED ->
          job.get().errorDetail() == null || job.get().errorDetail().isBlank()
              ? "JOB_FAILED"
              : job.get().errorDetail();
      case CANCELLED -> "JOB_CANCELLED";
      case SUCCEEDED -> "JOB_RENDER_INCONSISTENT";
      default -> null;
    };
  }

  private static RenderQuality parseQuality(String value) {
    if (value == null || value.isBlank()) {
      return RenderQuality.STANDARD;
    }
    return RenderQuality.parse(value)
        .orElseThrow(() ->
            ApplicationException.validation(
                "INVALID_RENDER_QUALITY", "quality must be DRAFT, STANDARD or HIGH."));
  }

  private static String normalizeKey(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    if (trimmed.isEmpty()) {
      return null;
    }
    if (trimmed.length() > 120) {
      throw ApplicationException.validation(
          "INVALID_IDEMPOTENCY_KEY", "Idempotency key must be at most 120 characters.");
    }
    return trimmed;
  }

  private static String safeFileName(String title) {
    String cleaned = title == null ? "" : title.trim().replaceAll("[^A-Za-z0-9._-]+", "-");
    cleaned = cleaned.replaceAll("-{2,}", "-").replaceAll("^-+|-+$", "");
    if (cleaned.isEmpty()) {
      return "video";
    }
    return cleaned.length() > 80 ? cleaned.substring(0, 80) : cleaned;
  }
}
