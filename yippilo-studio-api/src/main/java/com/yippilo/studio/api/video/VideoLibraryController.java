package com.yippilo.studio.api.video;

import com.yippilo.studio.api.video.VideoLibraryDtos.PublishNowRequest;
import com.yippilo.studio.api.video.VideoLibraryDtos.PublishNowTargetResponse;
import com.yippilo.studio.api.video.VideoLibraryDtos.VideoLibraryItemResponse;
import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.social.PublishNowService;
import com.yippilo.studio.application.video.VideoLibraryQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Video Library (persona 1): generated/published videos with targets, failures and retries. */
@RestController
@RequestMapping("/api/v1/videos")
@Tag(name = "Videos")
public class VideoLibraryController {

  private final VideoLibraryQueryService libraryService;
  private final PublishNowService publishNowService;
  private final UserContextResolver contextResolver;

  public VideoLibraryController(
      VideoLibraryQueryService libraryService,
      PublishNowService publishNowService,
      UserContextResolver contextResolver) {
    this.libraryService = libraryService;
    this.publishNowService = publishNowService;
    this.contextResolver = contextResolver;
  }

  @GetMapping("/library")
  @Operation(
      summary =
          "Video Library: generated and published videos with preview availability, publishing"
              + " targets (account, status, failure reason) and retry affordances")
  public List<VideoLibraryItemResponse> library(
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String platform,
      @RequestParam(required = false) Integer limit,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return libraryService.list(context.userId(), context.userId(), status, platform, limit).stream()
        .map(VideoLibraryItemResponse::from)
        .toList();
  }

  @PostMapping("/{videoId}/publish-now")
  @Operation(
      summary =
          "Publish a rendered video immediately to the selected accounts with generated caption"
              + " and hashtags")
  public List<PublishNowTargetResponse> publishNow(
      @PathVariable UUID videoId,
      @RequestBody PublishNowRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return publishNowService
        .publishNow(
            context.userId(),
            context.userId(),
            videoId,
            body == null ? null : body.socialAccountIds())
        .stream()
        .map(PublishNowTargetResponse::from)
        .toList();
  }
}
