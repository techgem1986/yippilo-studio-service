package com.yippilo.studio.api.content;

import com.yippilo.studio.api.content.JourneyDtos.JourneyOptions;
import com.yippilo.studio.api.content.JourneyDtos.VoicePreviewRequest;
import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.content.JourneyVoicePreviewService;
import com.yippilo.studio.application.content.port.ArtStylePreviewLibrary;
import com.yippilo.studio.application.content.port.StudioMusicLibrary;
import com.yippilo.studio.application.shared.ApplicationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Presets, provider-generated voice samples and bundled music loops for the guided "Create a video"
 * journey. Voice samples use the user's routed speech provider so they sound exactly like the
 * narration; music loops are the same files the renderer mixes into the video.
 */
@RestController
@RequestMapping("/api/v1/journey")
@Tag(name = "Content")
public class JourneyController {

  private final JourneyVoicePreviewService voicePreviewService;
  private final StudioMusicLibrary studioMusicLibrary;
  private final ArtStylePreviewLibrary artStylePreviewLibrary;
  private final UserContextResolver contextResolver;

  public JourneyController(
      JourneyVoicePreviewService voicePreviewService,
      StudioMusicLibrary studioMusicLibrary,
      ArtStylePreviewLibrary artStylePreviewLibrary,
      UserContextResolver contextResolver) {
    this.voicePreviewService = voicePreviewService;
    this.studioMusicLibrary = studioMusicLibrary;
    this.artStylePreviewLibrary = artStylePreviewLibrary;
    this.contextResolver = contextResolver;
  }

  @GetMapping("/options")
  @Operation(
      summary =
          "Predefined journey presets: niches, languages, voices, background music, art styles,"
              + " caption styles, visual effects and durations")
  public JourneyOptions options() {
    return JourneyOptions.fromCatalog(artStylePreviewLibrary);
  }

  @GetMapping("/music/{trackId}/preview")
  @Operation(
      summary =
          "Bundled background-music loop for a journey preset (the same track the video renders"
              + " with)")
  public ResponseEntity<byte[]> previewMusic(@PathVariable String trackId) {
    StudioMusicLibrary.Track track =
        studioMusicLibrary
            .find(trackId)
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "MUSIC_TRACK_NOT_FOUND", "Unknown background music track: " + trackId));
    return ResponseEntity.ok()
        .contentType(mediaType(track.mimeType(), "audio/mpeg"))
        .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            "inline; filename=\"" + track.id() + "." + track.extension() + "\"")
        .body(track.audio());
  }

  @GetMapping("/art-styles/{styleId}/preview")
  @Operation(summary = "Bundled preview thumbnail for an art style preset (rendered in that style)")
  public ResponseEntity<byte[]> previewArtStyle(@PathVariable String styleId) {
    ArtStylePreviewLibrary.Preview preview =
        artStylePreviewLibrary
            .find(styleId)
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "ART_STYLE_NOT_FOUND", "Unknown art style: " + styleId));
    return ResponseEntity.ok()
        .contentType(mediaType(preview.mimeType(), "image/jpeg"))
        .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
        .body(preview.image());
  }

  @PostMapping("/voices/{voiceId}/preview")
  @Operation(
      summary =
          "Generate a short voice sample with the user's speech provider (real voice id and"
              + " narration language)")
  public ResponseEntity<byte[]> previewVoice(
      @PathVariable String voiceId,
      @RequestBody(required = false) VoicePreviewRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    JourneyVoicePreviewService.VoicePreview preview =
        voicePreviewService.preview(
            context.userId(), context.userId(), voiceId, body == null ? null : body.language());
    return ResponseEntity.ok()
        .contentType(mediaType(preview.mimeType(), "audio/mpeg"))
        .cacheControl(CacheControl.noStore())
        .header("X-Studio-Voice", preview.voiceId())
        .body(preview.audio());
  }

  private static MediaType mediaType(String mimeType, String fallback) {
    try {
      return MediaType.parseMediaType(mimeType == null || mimeType.isBlank() ? fallback : mimeType);
    } catch (RuntimeException exception) {
      return MediaType.parseMediaType(fallback);
    }
  }
}
