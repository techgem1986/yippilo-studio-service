package com.yippilo.studio.api.video;

import static com.yippilo.studio.api.jobs.JobDtos.JobResponse;
import static com.yippilo.studio.api.video.VideoDtos.AddSceneRequest;
import static com.yippilo.studio.api.video.VideoDtos.CreateVideoRequest;
import static com.yippilo.studio.api.video.VideoDtos.QualityOverrideRequest;
import static com.yippilo.studio.api.video.VideoDtos.QualityOverrideResponse;
import static com.yippilo.studio.api.video.VideoDtos.RenderRequest;
import static com.yippilo.studio.api.video.VideoDtos.ReorderScenesRequest;
import static com.yippilo.studio.api.video.VideoDtos.SceneManifestRequest;
import static com.yippilo.studio.api.video.VideoDtos.UpdateSceneRequest;
import static com.yippilo.studio.api.video.VideoDtos.UpdateVideoRequest;
import static com.yippilo.studio.api.video.VideoDtos.VideoProjectResponse;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.media.port.ObjectStorageException;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.video.VideoProjectService;
import com.yippilo.studio.application.video.VideoProjectService.ManifestSceneCommand;
import com.yippilo.studio.application.video.VideoProjectService.UpdateManifestCommand;
import com.yippilo.studio.application.video.VideoProjectService.UpdateSettingsCommand;
import com.yippilo.studio.application.video.VideoRenderService;
import com.yippilo.studio.application.video.VideoRenderService.RenderCommand;
import com.yippilo.studio.application.video.VideoRenderService.RenderStream;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.InputStream;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Video project, timeline manifest, render queueing and output endpoints (FR-VID-001..016). */
@RestController
@RequestMapping("/api/v1/videos")
@Tag(name = "Videos")
public class VideoController {

  private final VideoProjectService projectService;
  private final VideoRenderService renderService;
  private final ObjectStoragePort storage;
  private final UserContextResolver contextResolver;

  public VideoController(
      VideoProjectService projectService,
      VideoRenderService renderService,
      ObjectStoragePort storage,
      UserContextResolver contextResolver) {
    this.projectService = projectService;
    this.renderService = renderService;
    this.storage = storage;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List video projects with manifests and render history")
  public List<VideoProjectResponse> list(
      Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return projectService.list(context.userId(), context.userId()).stream()
        .map(VideoProjectResponse::from)
        .toList();
  }

  @PostMapping
  @Operation(summary = "Create a video project from an approved script")
  public ResponseEntity<VideoProjectResponse> create(
      @Valid @RequestBody CreateVideoRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    VideoProjectService.ProjectDetail created =
        projectService.createFromScript(
            context.userId(),
            context.userId(),
            new VideoProjectService.CreateVideoCommand(body.scriptId(), body.title()));
    return ResponseEntity.created(URI.create("/api/v1/videos/" + created.project().id()))
        .body(VideoProjectResponse.from(created));
  }

  @GetMapping("/{id}")
  @Operation(summary = "Project with manifest, scenes and render history")
  public VideoProjectResponse get(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return VideoProjectResponse.from(projectService.get(context.userId(), context.userId(), id));
  }

  @PutMapping("/{id}")
  @Operation(summary = "Update project settings (aspect ratio, resolution, fps, watermark, audio)")
  public VideoProjectResponse update(
      @PathVariable UUID id,
      @Valid @RequestBody UpdateVideoRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return VideoProjectResponse.from(
        projectService.updateSettings(
            context.userId(),
            context.userId(),
            id,
            new UpdateSettingsCommand(
                body.title(),
                body.aspectRatio(),
                body.resolution(),
                body.fps(),
                body.subtitleStyle(),
                body.captionStyle(),
                body.brandWatermark(),
                body.musicTrackId(),
                body.clearMusicTrack() != null && body.clearMusicTrack(),
                body.narrationTrackId(),
                body.clearNarrationTrack() != null && body.clearNarrationTrack(),
                body.brandingEnabled(),
                body.brandName(),
                body.brandLogoAssetId(),
                body.brandIntroEnabled())));
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "Delete a video project (ADMIN) and its stored render outputs")
  public ResponseEntity<Void> delete(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    projectService.deleteProject(context.userId(), context.userId(), id);
    return ResponseEntity.noContent().build();
  }

  @PutMapping("/{id}/manifest")
  @Operation(summary = "Replace the scene manifest (revision-checked rendering source of truth)")
  public VideoProjectResponse updateManifest(
      @PathVariable UUID id,
      @Valid @RequestBody SceneManifestRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    List<ManifestSceneCommand> scenes =
        body.scenes() == null
            ? List.of()
            : body.scenes().stream()
                .map(scene ->
                    new ManifestSceneCommand(
                        scene.id(),
                        scene.durationSeconds(),
                        scene.visualType(),
                        scene.assetId(),
                        scene.motionEffect(),
                        scene.transition(),
                        scene.narration(),
                        scene.subtitle()))
                .toList();
    return VideoProjectResponse.from(
        projectService.updateManifest(
            context.userId(),
            context.userId(),
            id,
            new UpdateManifestCommand(
                body.revision(), body.aspectRatio(), body.resolution(), body.fps(), scenes)));
  }

  @PostMapping("/{id}/scenes")
  @Operation(summary = "Add a scene from an owned IMAGE/VIDEO_CLIP asset")
  public ResponseEntity<VideoProjectResponse> addScene(
      @PathVariable UUID id,
      @Valid @RequestBody AddSceneRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    VideoProjectService.ProjectDetail detail =
        projectService.addScene(
            context.userId(),
            context.userId(),
            id,
            new VideoProjectService.AddSceneCommand(
                body.assetId(), body.durationSeconds(), body.subtitle()));
    return ResponseEntity.status(HttpStatus.CREATED).body(VideoProjectResponse.from(detail));
  }

  @PostMapping("/{id}/scenes/reorder")
  @Operation(summary = "Reorder scenes")
  public VideoProjectResponse reorderScenes(
      @PathVariable UUID id,
      @Valid @RequestBody ReorderScenesRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return VideoProjectResponse.from(
        projectService.reorderScenes(context.userId(), context.userId(), id, body.sceneIds()));
  }

  @PatchMapping("/{id}/scenes/{sceneId}")
  @Operation(summary = "Edit scene duration, motion, transition, subtitle, narration or asset")
  public VideoProjectResponse updateScene(
      @PathVariable UUID id,
      @PathVariable UUID sceneId,
      @Valid @RequestBody UpdateSceneRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return VideoProjectResponse.from(
        projectService.updateScene(
            context.userId(),
            context.userId(),
            id,
            sceneId,
            new VideoProjectService.UpdateSceneCommand(
                body.durationSeconds(),
                body.assetId(),
                body.motionEffect(),
                body.transition(),
                body.narration(),
                body.subtitle())));
  }

  @DeleteMapping("/{id}/scenes/{sceneId}")
  @Operation(summary = "Remove a scene (a timeline keeps at least one scene)")
  public VideoProjectResponse removeScene(
      @PathVariable UUID id,
      @PathVariable UUID sceneId,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return VideoProjectResponse.from(
        projectService.removeScene(context.userId(), context.userId(), id, sceneId));
  }

  @PostMapping("/{id}/render")
  @Operation(summary = "Queue an FFmpeg render (idempotent per manifest revision/quality)")
  public ResponseEntity<JobResponse> render(
      @PathVariable UUID id,
      @RequestBody(required = false) RenderRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    BackgroundJob job =
        renderService.requestRender(
            context.userId(),
            context.userId(),
            id,
            new RenderCommand(
                body == null ? null : body.quality(), body == null ? null : body.idempotencyKey()));
    return accepted(job);
  }

  @PostMapping("/{id}/renders/{renderId}/quality-override")
  @Operation(
      summary =
          "Record an audited override of the publication quality gate for one finished render",
      description =
          "The override is bound to this render attempt and stores the codes it overrode; record it before"
              + " creating or uploading a publishing job for a render the quality gate held.")
  public ResponseEntity<QualityOverrideResponse> overrideQualityGate(
      @PathVariable UUID id,
      @PathVariable UUID renderId,
      @Valid @RequestBody QualityOverrideRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return ResponseEntity.ok(
        QualityOverrideResponse.from(
            projectService.overrideQualityGate(
                context.userId(), context.userId(), id, renderId, body.reason())));
  }

  @PostMapping("/{id}/renders/{renderId}/retry")
  @Operation(summary = "Retry a failed render as a new immutable attempt")
  public ResponseEntity<JobResponse> retry(
      @PathVariable UUID id,
      @PathVariable UUID renderId,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return accepted(renderService.retryRender(context.userId(), context.userId(), id, renderId));
  }

  @GetMapping("/{id}/preview")
  @Operation(summary = "Stream the latest successful render (user-protected)")
  public ResponseEntity<Resource> preview(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return stream(renderService.latestVideo(context.userId(), context.userId(), id), false);
  }

  @GetMapping("/{id}/download")
  @Operation(summary = "Download the latest successful MP4")
  public ResponseEntity<Resource> download(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return stream(renderService.latestVideo(context.userId(), context.userId(), id), true);
  }

  @GetMapping("/{id}/thumbnail")
  @Operation(summary = "Latest successful render thumbnail")
  public ResponseEntity<byte[]> thumbnail(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    RenderStream stream = renderService.latestThumbnail(context.userId(), context.userId(), id);
    byte[] bytes;
    try {
      bytes = storage.get(stream.objectKey());
    } catch (ObjectStorageException exception) {
      throw ApplicationException.serviceUnavailable(
          "STORAGE_UNAVAILABLE", "Object storage is unavailable; the thumbnail could not be read.");
    }
    return ResponseEntity.ok()
        .contentType(MediaType.IMAGE_JPEG)
        .contentLength(bytes.length)
        .cacheControl(CacheControl.noStore())
        .body(bytes);
  }

  private ResponseEntity<Resource> stream(RenderStream stream, boolean attachment) {
    InputStream input;
    try {
      input = storage.openStream(stream.objectKey());
    } catch (ObjectStorageException exception) {
      throw ApplicationException.serviceUnavailable(
          "STORAGE_UNAVAILABLE",
          "Object storage is unavailable; the render output could not be read.");
    }
    MediaType mediaType = MediaType.parseMediaType(stream.contentType());
    ContentDisposition disposition =
        ContentDisposition.builder(attachment ? "attachment" : "inline")
            .filename(stream.fileName())
            .build();
    ResponseEntity.BodyBuilder builder =
        ResponseEntity.ok()
            .contentType(mediaType)
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
    if (stream.sizeBytes() >= 0) {
      builder.contentLength(stream.sizeBytes());
    }
    return builder.body(new StreamResource(input, stream.sizeBytes()));
  }

  private static ResponseEntity<JobResponse> accepted(BackgroundJob job) {
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(JobResponse.from(job));
  }

  /** Resource wrapper that reports a known content length and streams once. */
  private static final class StreamResource extends AbstractResource {
    private final InputStream stream;
    private final long length;

    private StreamResource(InputStream stream, long length) {
      this.stream = stream;
      this.length = length;
    }

    @Override
    public String getDescription() {
      return "video render stream";
    }

    @Override
    public InputStream getInputStream() {
      return stream;
    }

    @Override
    public boolean exists() {
      return true;
    }

    @Override
    public long contentLength() {
      return length;
    }
  }
}
