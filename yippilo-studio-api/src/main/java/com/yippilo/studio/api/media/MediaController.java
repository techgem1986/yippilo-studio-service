package com.yippilo.studio.api.media;

import static com.yippilo.studio.api.jobs.JobDtos.JobResponse;
import static com.yippilo.studio.api.media.MediaDtos.GenerateMediaRequest;
import static com.yippilo.studio.api.media.MediaDtos.MediaAssetPageResponse;
import static com.yippilo.studio.api.media.MediaDtos.MediaAssetResponse;
import static com.yippilo.studio.api.media.MediaDtos.MediaVersionResponse;
import static com.yippilo.studio.api.media.MediaDtos.RegenerateMediaRequest;

import com.yippilo.studio.api.web.RequestCorrelationFilter;
import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.media.MediaAssetService;
import com.yippilo.studio.application.media.MediaGenerationService;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Media library and capability-backed generation endpoints (FR-MEDIA-001..011). */
@RestController
@RequestMapping("/api/v1/media")
@Tag(name = "Media")
public class MediaController {

  private final MediaAssetService assetService;
  private final MediaGenerationService generationService;
  private final WorkspaceContextResolver contextResolver;

  public MediaController(
      MediaAssetService assetService,
      MediaGenerationService generationService,
      WorkspaceContextResolver contextResolver) {
    this.assetService = assetService;
    this.generationService = generationService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "Browse workspace media assets")
  public MediaAssetPageResponse list(
      @RequestParam(required = false) String kind,
      @RequestParam(required = false) UUID seriesId,
      @RequestParam(required = false) UUID scriptId,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return MediaAssetPageResponse.from(
        assetService.list(
            context.userId(), context.workspaceId(), kind, seriesId, scriptId, q, page, size));
  }

  @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(summary = "Upload external media with content validation and provenance")
  public MediaAssetResponse upload(
      @RequestPart("file") MultipartFile file,
      @RequestParam(required = false) String label,
      @RequestParam(required = false) String license,
      @RequestParam(required = false) String attribution,
      @RequestParam(required = false) String kind,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    try (InputStream content = file.getInputStream()) {
      return MediaAssetResponse.from(
          assetService.upload(
              context.userId(),
              context.workspaceId(),
              new MediaAssetService.UploadCommand(
                  file.getOriginalFilename(),
                  file.getContentType(),
                  kind,
                  label,
                  license,
                  attribution,
                  file.getSize(),
                  content)));
    } catch (IOException exception) {
      throw ApplicationException.validation(
          "INVALID_UPLOAD", "The uploaded file could not be read.");
    }
  }

  @GetMapping("/{id}")
  @Operation(summary = "Asset metadata with provenance")
  public MediaAssetResponse get(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return MediaAssetResponse.from(assetService.get(context.userId(), context.workspaceId(), id));
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "Delete an asset and its stored objects (ADMIN)")
  public ResponseEntity<Void> delete(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    assetService.delete(context.userId(), context.workspaceId(), id);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/{id}/download")
  @Operation(summary = "Short-lived signed download URL for the current version")
  public ResponseEntity<Void> download(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    MediaAssetService.DownloadLink link =
        assetService.downloadLink(context.userId(), context.workspaceId(), id);
    return ResponseEntity.status(HttpStatus.FOUND)
        .location(link.uri())
        .cacheControl(CacheControl.noStore())
        .header("X-Content-Type-Options", "nosniff")
        .build();
  }

  @GetMapping("/{id}/versions")
  @Operation(summary = "Immutable media version history")
  public List<MediaVersionResponse> versions(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return assetService.versions(context.userId(), context.workspaceId(), id).stream()
        .map(MediaVersionResponse::from)
        .toList();
  }

  @PostMapping("/images/generate")
  @Operation(summary = "Generate an image through the routed image model")
  public ResponseEntity<JobResponse> generateImage(
      @Valid @RequestBody GenerateMediaRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return accepted(
        generationService.enqueueImage(
            context.userId(),
            context.workspaceId(),
            new MediaGenerationService.GenerateImageCommand(
                body.seriesId(),
                body.scriptId(),
                body.sceneId(),
                body.prompt(),
                body.style(),
                body.width(),
                body.height(),
                body.idempotencyKey(),
                RequestCorrelationFilter.from(request))));
  }

  @PostMapping("/video-clips/generate")
  @Operation(summary = "Generate an AI video clip through the routed video model")
  public ResponseEntity<JobResponse> generateVideoClip(
      @Valid @RequestBody GenerateMediaRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return accepted(
        generationService.enqueueVideoClip(
            context.userId(),
            context.workspaceId(),
            new MediaGenerationService.GenerateVideoClipCommand(
                body.seriesId(),
                body.scriptId(),
                body.sceneId(),
                body.prompt(),
                body.style(),
                body.durationSeconds(),
                null,
                body.idempotencyKey(),
                RequestCorrelationFilter.from(request))));
  }

  @PostMapping("/audio/generate")
  @Operation(summary = "Generate narration, background music or subtitles")
  public ResponseEntity<JobResponse> generateAudio(
      @Valid @RequestBody GenerateMediaRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    String requestId = RequestCorrelationFilter.from(request);
    String kind = body.kind() == null ? "" : body.kind().trim().toUpperCase(Locale.ROOT);
    BackgroundJob job =
        switch (kind) {
          case "AUDIO", "NARRATION", "VOICE" ->
              generationService.enqueueNarration(
                  context.userId(),
                  context.workspaceId(),
                  new MediaGenerationService.GenerateNarrationCommand(
                      body.seriesId(),
                      body.scriptId(),
                      body.sceneId(),
                      narrationText(body),
                      body.voice(),
                      body.style(),
                      body.idempotencyKey(),
                      requestId));
          case "MUSIC" ->
              generationService.enqueueMusic(
                  context.userId(),
                  context.workspaceId(),
                  new MediaGenerationService.GenerateMusicCommand(
                      body.seriesId(),
                      body.scriptId(),
                      body.sceneId(),
                      body.prompt(),
                      body.style(),
                      body.durationSeconds(),
                      body.idempotencyKey(),
                      requestId));
          case "SUBTITLE", "SUBTITLES" ->
              generationService.enqueueSubtitles(
                  context.userId(),
                  context.workspaceId(),
                  new MediaGenerationService.GenerateSubtitleCommand(
                      body.seriesId(),
                      body.scriptId(),
                      body.sceneId(),
                      body.text(),
                      body.assetId(),
                      body.language(),
                      body.idempotencyKey(),
                      requestId));
          default ->
              throw ApplicationException.validation(
                  "INVALID_MEDIA_KIND", "kind must be AUDIO (narration), MUSIC, or SUBTITLE.");
        };
    return accepted(job);
  }

  @PostMapping("/{id}/regenerate")
  @Operation(summary = "Regenerate an AI asset as a new immutable version")
  public ResponseEntity<JobResponse> regenerate(
      @PathVariable UUID id,
      @RequestBody(required = false) RegenerateMediaRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    String idempotencyKey = body == null ? null : body.idempotencyKey();
    return accepted(
        generationService.enqueueRegenerate(
            context.userId(),
            context.workspaceId(),
            id,
            new MediaGenerationService.RegenerateCommand(
                idempotencyKey, RequestCorrelationFilter.from(request))));
  }

  private static String narrationText(GenerateMediaRequest body) {
    if (body.text() != null && !body.text().isBlank()) {
      return body.text();
    }
    return body.prompt();
  }

  private static ResponseEntity<JobResponse> accepted(BackgroundJob job) {
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(JobResponse.from(job));
  }
}
