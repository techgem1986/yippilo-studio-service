package com.yippilo.studio.application.video;

import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.media.MediaObjectKeys;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.media.port.ObjectStorageException;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.application.video.port.RenderException;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.application.video.port.VideoSceneRepository;
import com.yippilo.studio.domain.media.MediaAsset;
import com.yippilo.studio.domain.media.MediaAssetVersion;
import com.yippilo.studio.domain.media.MediaKind;
import com.yippilo.studio.domain.video.RenderStatus;
import com.yippilo.studio.domain.video.SubtitleStyle;
import com.yippilo.studio.domain.video.TransitionKind;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoScene;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Executes a queued render attempt (T044): stages the manifest's assets from object storage into a
 * per-render work directory, generates subtitle/watermark overlay PNGs, runs the FFmpeg renderer
 * (which validates the MP4 with ffprobe), stores the MP4 and thumbnail back in object storage and
 * drives the render/job/project state machines. Failures are recorded on the attempt with a bounded
 * code+reason; a successful output is never overwritten.
 */
public final class VideoRenderExecutor {

  private record AssetSnapshot(MediaAsset asset, MediaAssetVersion version) {}

  private record SceneSnapshot(VideoScene scene, MediaAssetVersion version) {}

  private record RenderSnapshot(
      VideoRender render,
      VideoProject project,
      List<SceneSnapshot> scenes,
      AssetSnapshot music,
      AssetSnapshot narration) {}

  /** Internal failure carrying an application error code and a bounded, secret-free message. */
  private static final class RenderFailure extends RuntimeException {
    private final String code;

    RenderFailure(String code, String message) {
      super(message);
      this.code = code;
    }
  }

  private final VideoProjectRepository projectRepository;
  private final VideoSceneRepository sceneRepository;
  private final VideoRenderRepository renderRepository;
  private final MediaAssetRepository assetRepository;
  private final ObjectStoragePort storage;
  private final MediaRenderer mediaRenderer;
  private final TextOverlayRenderer textOverlayRenderer;
  private final JobService jobService;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final Clock clock;
  private final Path workDirRoot;

  public VideoRenderExecutor(
      VideoProjectRepository projectRepository,
      VideoSceneRepository sceneRepository,
      VideoRenderRepository renderRepository,
      MediaAssetRepository assetRepository,
      ObjectStoragePort storage,
      MediaRenderer mediaRenderer,
      TextOverlayRenderer textOverlayRenderer,
      JobService jobService,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock,
      Path workDirRoot) {
    this.projectRepository = projectRepository;
    this.sceneRepository = sceneRepository;
    this.renderRepository = renderRepository;
    this.assetRepository = assetRepository;
    this.storage = storage;
    this.mediaRenderer = mediaRenderer;
    this.textOverlayRenderer = textOverlayRenderer;
    this.jobService = jobService;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.clock = clock;
    this.workDirRoot = workDirRoot.toAbsolutePath().normalize();
  }

  /** Runs one render attempt; never throws, all failures are persisted on render/job/project. */
  public void execute(UUID jobId, UUID renderId, UUID projectId, UUID workspaceId) {
    VideoRender existing = renderRepository.findById(renderId).orElse(null);
    if (existing == null
        || existing.status().isTerminal()
        || !existing.projectId().equals(projectId)
        || !existing.workspaceId().equals(workspaceId)) {
      return;
    }
    Path workDir = workDirRoot.resolve("render-" + renderId);
    boolean claimed = false;
    try {
      RenderSnapshot snapshot = claimRunning(renderId, projectId, workspaceId);
      if (snapshot == null) {
        return;
      }
      claimed = true;
      runPipeline(jobId, renderId, projectId, workspaceId, workDir, snapshot);
    } catch (RenderFailure failure) {
      markFailed(
          jobId, renderId, projectId, workspaceId, failure.code + ": " + safeMessage(failure));
    } catch (RenderException failure) {
      markFailed(
          jobId,
          renderId,
          projectId,
          workspaceId,
          failure.code() + ": " + safeMessage(failure.getMessage()));
    } catch (com.yippilo.studio.application.shared.ApplicationException failure) {
      markFailed(
          jobId,
          renderId,
          projectId,
          workspaceId,
          failure.code() + ": " + safeMessage(failure.getMessage()));
    } catch (RuntimeException failure) {
      markFailed(
          jobId,
          renderId,
          projectId,
          workspaceId,
          "RENDER_UNEXPECTED: " + safeMessage(failure.getMessage()));
    } finally {
      if (claimed) {
        deleteWorkDir(workDir);
      }
    }
  }

  /**
   * Claims the attempt and captures all render inputs while the project row is locked. Manifest
   * edits made while the message was queued invalidate the attempt rather than producing output
   * whose contents disagree with its recorded revision.
   */
  private RenderSnapshot claimRunning(UUID renderId, UUID projectId, UUID workspaceId) {
    return transactions.inTransaction(() -> {
      VideoRender locked = renderRepository.findByIdForUpdate(renderId).orElse(null);
      if (locked == null || locked.status() != RenderStatus.QUEUED) {
        return null;
      }
      VideoProject project =
          projectRepository
              .findByIdForUpdate(projectId)
              .filter(candidate -> candidate.workspaceId().equals(workspaceId))
              .orElseThrow(() ->
                  new RenderFailure(
                      "VIDEO_PROJECT_NOT_FOUND", "The video project no longer exists."));
      if (project.manifestRevision() != locked.manifestRevision()) {
        throw new RenderFailure(
            "MANIFEST_REVISION_CHANGED",
            "The project changed after this render was queued; queue a new render.");
      }
      List<VideoScene> scenes = sceneRepository.listByProject(projectId);
      if (scenes.isEmpty()) {
        throw new RenderFailure("TIMELINE_REQUIRES_SCENE", "The timeline has no scenes.");
      }
      List<SceneSnapshot> sceneSnapshots = new ArrayList<>();
      for (int index = 0; index < scenes.size(); index++) {
        VideoScene scene = scenes.get(index);
        AssetSnapshot asset =
            requireAssetSnapshot(
                scene.assetId(),
                workspaceId,
                "Scene " + (index + 1),
                "SCENE_ASSET_REQUIRED",
                "Scene " + (index + 1) + " has no owned visual asset.");
        if (VideoManifestSupport.visualTypeFor(asset.asset()) != scene.visualType()) {
          throw new RenderFailure(
              "SCENE_ASSET_KIND_MISMATCH",
              "Scene " + (index + 1) + " asset does not match its visual type.");
        }
        sceneSnapshots.add(new SceneSnapshot(scene, asset.version()));
      }
      AssetSnapshot music =
          project.musicTrackId() == null
              ? null
              : requireTrackSnapshot(
                  project.musicTrackId(),
                  workspaceId,
                  List.of(MediaKind.MUSIC, MediaKind.AUDIO),
                  "musicTrackId");
      AssetSnapshot narration =
          project.narrationTrackId() == null
              ? null
              : requireTrackSnapshot(
                  project.narrationTrackId(),
                  workspaceId,
                  List.of(MediaKind.AUDIO),
                  "narrationTrackId");
      Instant now = clock.instant();
      VideoRender running = locked.running(now);
      renderRepository.update(running);
      if (project.productionStatus() != VideoProductionStatus.RENDERING) {
        projectRepository.update(project.withStatus(VideoProductionStatus.RENDERING, now));
      }
      return new RenderSnapshot(running, project, List.copyOf(sceneSnapshots), music, narration);
    });
  }

  private AssetSnapshot requireAssetSnapshot(
      UUID assetId, UUID workspaceId, String field, String missingCode, String missingMessage) {
    MediaAsset asset =
        assetRepository
            .findById(assetId)
            .filter(candidate -> candidate.workspaceId().equals(workspaceId))
            .orElseThrow(() -> new RenderFailure(missingCode, missingMessage));
    MediaAssetVersion version =
        assetRepository
            .findVersion(asset.id(), asset.currentVersion())
            .orElseThrow(() ->
                new RenderFailure("ASSET_VERSION_NOT_FOUND", field + " asset version is missing."));
    return new AssetSnapshot(asset, version);
  }

  private AssetSnapshot requireTrackSnapshot(
      UUID assetId, UUID workspaceId, List<MediaKind> allowedKinds, String field) {
    AssetSnapshot snapshot =
        requireAssetSnapshot(
            assetId,
            workspaceId,
            field,
            "INVALID_AUDIO_TRACK",
            field + " asset was not found in this workspace.");
    MediaAsset asset = snapshot.asset();
    if (!allowedKinds.contains(asset.kind())) {
      throw new RenderFailure(
          "INVALID_AUDIO_TRACK", field + " asset has an incompatible kind (" + asset.kind() + ").");
    }
    return snapshot;
  }

  private void runPipeline(
      UUID jobId,
      UUID renderId,
      UUID projectId,
      UUID workspaceId,
      Path workDir,
      RenderSnapshot snapshot) {
    jobService.progress(jobId, 20, "Preparing render inputs");
    VideoRender render = snapshot.render();
    VideoProject project = snapshot.project();
    try {
      Files.createDirectories(workDir);
    } catch (IOException exception) {
      throw new RenderFailure(
          "RENDER_WORKSPACE_ERROR", "Could not create the render work directory.");
    }
    int width = render.resolution().width(render.aspectRatio());
    int height = render.resolution().height(render.aspectRatio());
    Path musicFile = stageTrack(snapshot.music(), workDir, "music");
    Path narrationFile = stageTrack(snapshot.narration(), workDir, "narration");
    List<BigDecimal> plannedDurations = new ArrayList<>();
    List<TransitionKind> transitions = new ArrayList<>();
    for (SceneSnapshot sceneSnapshot : snapshot.scenes()) {
      plannedDurations.add(sceneSnapshot.scene().durationSeconds());
      transitions.add(sceneSnapshot.scene().transition());
    }
    List<BigDecimal> durations = alignToNarration(plannedDurations, transitions, narrationFile);
    List<MediaRenderer.SceneInput> sceneInputs = new ArrayList<>();
    for (int index = 0; index < snapshot.scenes().size(); index++) {
      SceneSnapshot sceneSnapshot = snapshot.scenes().get(index);
      int sceneNumber = index + 1;
      VideoScene scene = sceneSnapshot.scene();
      MediaAssetVersion version = sceneSnapshot.version();
      Path inputFile =
          workDir.resolve(
              "scene-"
                  + sceneNumber
                  + "."
                  + MediaObjectKeys.extensionForContentType(version.contentType()));
      copyObject(version.objectKey(), inputFile);
      BigDecimal duration = durations.get(index);
      sceneInputs.add(
          new MediaRenderer.SceneInput(
              inputFile,
              scene.visualType(),
              duration,
              scene.motionEffect(),
              scene.transition(),
              subtitleCues(
                  scene, sceneNumber, duration, width, height, workDir, project.subtitleStyle())));
    }
    renderAudioAndOutput(
        jobId,
        render,
        project,
        projectId,
        workspaceId,
        renderId,
        workDir,
        width,
        height,
        sceneInputs,
        musicFile,
        narrationFile);
  }

  /**
   * Aligns scene durations with the voiceover so cuts land on speech pauses and the voice is never
   * truncated. Falls back to the authored durations when the narration cannot be probed.
   */
  private List<BigDecimal> alignToNarration(
      List<BigDecimal> plannedDurations, List<TransitionKind> transitions, Path narrationFile) {
    if (narrationFile == null) {
      return plannedDurations;
    }
    try {
      BigDecimal narrationSeconds = mediaRenderer.audioDurationSeconds(narrationFile);
      List<MediaRenderer.SpeechPause> pauses = mediaRenderer.speechPauses(narrationFile);
      return NarrationTimeline.align(plannedDurations, transitions, narrationSeconds, pauses);
    } catch (RuntimeException failure) {
      return plannedDurations;
    }
  }

  /**
   * Renders one overlay PNG per caption cue and returns the timed cues for the scene. Captions are
   * split and spread over the scene duration so they follow the narration.
   */
  private List<MediaRenderer.SubtitleCue> subtitleCues(
      VideoScene scene,
      int sceneNumber,
      BigDecimal duration,
      int width,
      int height,
      Path workDir,
      SubtitleStyle style) {
    List<CaptionPlan.Cue> plan = CaptionPlan.cues(scene.subtitle(), duration);
    List<MediaRenderer.SubtitleCue> cues = new ArrayList<>(plan.size());
    for (int cueIndex = 0; cueIndex < plan.size(); cueIndex++) {
      CaptionPlan.Cue cue = plan.get(cueIndex);
      Path image = workDir.resolve("subtitle-" + sceneNumber + "-" + (cueIndex + 1) + ".png");
      writeFile(image, textOverlayRenderer.captionBandPng(width, height, cue.text(), style));
      cues.add(new MediaRenderer.SubtitleCue(image, cue.startSeconds(), cue.endSeconds()));
    }
    return cues;
  }

  private void renderAudioAndOutput(
      UUID jobId,
      VideoRender render,
      VideoProject project,
      UUID projectId,
      UUID workspaceId,
      UUID renderId,
      Path workDir,
      int width,
      int height,
      List<MediaRenderer.SceneInput> sceneInputs,
      Path musicFile,
      Path narrationFile) {
    Path watermarkImage = null;
    if (project.brandWatermark()) {
      watermarkImage = workDir.resolve("watermark.png");
      writeFile(watermarkImage, textOverlayRenderer.watermarkPng(width, height, null));
    }
    jobService.progress(jobId, 35, "Rendering with FFmpeg");
    Path outputFile = workDir.resolve("output.mp4");
    Path thumbnailFile = workDir.resolve("thumbnail.jpg");
    MediaRenderer.RenderResult result =
        mediaRenderer.render(
            new MediaRenderer.RenderRequest(
                workDir,
                width,
                height,
                render.fps(),
                render.quality(),
                sceneInputs,
                musicFile,
                narrationFile,
                watermarkImage,
                outputFile,
                thumbnailFile));
    jobService.progress(jobId, 80, "Storing render output");
    String outputKey =
        "workspaces/"
            + workspaceId
            + "/videos/"
            + projectId
            + "/renders/"
            + renderId
            + "/output.mp4";
    String thumbnailKey =
        "workspaces/"
            + workspaceId
            + "/videos/"
            + projectId
            + "/renders/"
            + renderId
            + "/thumbnail.jpg";
    ObjectStoragePort.StoredObject stored = putFile(outputKey, result.outputFile(), "video/mp4");
    ObjectStoragePort.StoredObject storedThumbnail =
        putFile(thumbnailKey, result.thumbnailFile(), "image/jpeg");
    Instant finished = clock.instant();
    transactions.inTransaction(() -> {
      VideoRender locked =
          renderRepository
              .findByIdForUpdate(renderId)
              .orElseThrow(() ->
                  new RenderFailure("RENDER_NOT_FOUND", "The render attempt no longer exists."));
      VideoRender succeeded =
          locked.succeeded(
              outputKey,
              thumbnailKey,
              "video/mp4",
              stored.sizeBytes(),
              result.durationSeconds(),
              finished);
      renderRepository.update(succeeded);
      projectRepository
          .findByIdForUpdate(projectId)
          .ifPresent(updated ->
              projectRepository.update(updated.withStatus(VideoProductionStatus.READY, finished)));
      auditPort.record(
          new AuditEntry(
              workspaceId,
              locked.createdBy(),
              "VIDEO_RENDER_SUCCEEDED",
              "video_render",
              renderId.toString(),
              Map.of(
                  "projectId", projectId.toString(),
                  "version", locked.version(),
                  "sizeBytes", stored.sizeBytes(),
                  "thumbnailBytes", storedThumbnail.sizeBytes(),
                  "durationSeconds", result.durationSeconds().toPlainString())));
    });
    jobService.complete(jobId, renderId, "Render v" + render.version() + " ready");
  }

  private Path stageTrack(AssetSnapshot track, Path workDir, String name) {
    if (track == null) {
      return null;
    }
    MediaAssetVersion version = track.version();
    Path target =
        workDir.resolve(
            name + "." + MediaObjectKeys.extensionForContentType(version.contentType()));
    copyObject(version.objectKey(), target);
    return target;
  }

  private void copyObject(String objectKey, Path target) {
    try (InputStream input = storage.openStream(objectKey)) {
      Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
    } catch (ObjectStorageException exception) {
      throw new RenderFailure(
          "STORAGE_UNAVAILABLE", "Could not read a source asset from object storage.");
    } catch (IOException exception) {
      throw new RenderFailure("RENDER_WORKSPACE_ERROR", "Could not stage a render input file.");
    }
  }

  private static void writeFile(Path target, byte[] content) {
    try {
      Files.write(target, content);
    } catch (IOException exception) {
      throw new RenderFailure("RENDER_WORKSPACE_ERROR", "Could not write a render overlay file.");
    }
  }

  private ObjectStoragePort.StoredObject putFile(String objectKey, Path file, String contentType) {
    try (InputStream input = Files.newInputStream(file)) {
      return storage.put(objectKey, input, Files.size(file), contentType);
    } catch (ObjectStorageException exception) {
      throw new RenderFailure("STORAGE_UNAVAILABLE", "Could not store the render output.");
    } catch (IOException exception) {
      throw new RenderFailure("RENDER_WORKSPACE_ERROR", "Could not read the render output file.");
    }
  }

  private void markFailed(
      UUID jobId, UUID renderId, UUID projectId, UUID workspaceId, String failure) {
    Instant now = clock.instant();
    String reason = truncate(failure, 500);
    transactions.inTransaction(() -> {
      VideoRender locked = renderRepository.findByIdForUpdate(renderId).orElse(null);
      if (locked == null || locked.status().isTerminal()) {
        return;
      }
      renderRepository.update(locked.failed(reason, now));
      projectRepository
          .findByIdForUpdate(projectId)
          .ifPresent(project -> {
            if (project.productionStatus() == VideoProductionStatus.RENDERING
                || project.productionStatus() == VideoProductionStatus.RENDER_QUEUED) {
              projectRepository.update(project.withStatus(VideoProductionStatus.FAILED, now));
            }
          });
      auditPort.record(
          new AuditEntry(
              workspaceId,
              locked.createdBy(),
              "VIDEO_RENDER_FAILED",
              "video_render",
              renderId.toString(),
              Map.of("projectId", projectId.toString(), "reason", reason)));
    });
    jobService.fail(jobId, reason);
  }

  private void deleteWorkDir(Path workDir) {
    Path normalized = workDir.toAbsolutePath().normalize();
    if (!normalized.startsWith(workDirRoot) || !Files.exists(normalized)) {
      return;
    }
    try (Stream<Path> paths = Files.walk(normalized)) {
      paths
          .sorted(Comparator.reverseOrder())
          .forEach(path -> {
            try {
              Files.deleteIfExists(path);
            } catch (IOException ignored) {
              // Best-effort cleanup of the per-render scratch directory.
            }
          });
    } catch (IOException ignored) {
      // Best-effort cleanup of the per-render scratch directory.
    }
  }

  private static String safeMessage(Throwable throwable) {
    return safeMessage(throwable == null ? null : throwable.getMessage());
  }

  private static String safeMessage(String message) {
    if (message == null || message.isBlank()) {
      return "Render failed.";
    }
    String flattened = message.replaceAll("\\s+", " ").trim();
    return flattened.length() > 300 ? flattened.substring(0, 300) : flattened;
  }

  private static String truncate(String value, int max) {
    return value == null ? null : value.length() <= max ? value : value.substring(0, max);
  }
}
