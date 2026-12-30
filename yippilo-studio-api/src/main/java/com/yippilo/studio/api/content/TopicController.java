package com.yippilo.studio.api.content;

import static com.yippilo.studio.api.content.ContentDtos.GenerateTopicsRequest;
import static com.yippilo.studio.api.content.ContentDtos.TopicResponse;
import static com.yippilo.studio.api.jobs.JobDtos.JobResponse;

import com.yippilo.studio.api.web.RequestCorrelationFilter;
import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.content.TopicService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Topic generation, selection and listing endpoints (FR-CONT-006/007). */
@RestController
@RequestMapping("/api/v1/topics")
@Tag(name = "Content")
public class TopicController {

  private final TopicService topicService;
  private final WorkspaceContextResolver contextResolver;

  public TopicController(TopicService topicService, WorkspaceContextResolver contextResolver) {
    this.topicService = topicService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List topics for a series")
  public List<TopicResponse> list(
      @RequestParam UUID seriesId, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return topicService.list(context.userId(), context.workspaceId(), seriesId).stream()
        .map(TopicResponse::from)
        .toList();
  }

  @PostMapping("/generate")
  @Operation(summary = "Queue topic generation with duplicate prevention")
  public ResponseEntity<JobResponse> generate(
      @Valid @RequestBody GenerateTopicsRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(
            JobResponse.from(
                topicService.enqueueGenerate(
                    context.userId(),
                    context.workspaceId(),
                    body.seriesId(),
                    body.count(),
                    body.idempotencyKey(),
                    RequestCorrelationFilter.from(request))));
  }

  @PostMapping("/{id}/select")
  @Operation(summary = "Select the topic for a series")
  public TopicResponse select(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return TopicResponse.from(topicService.select(context.userId(), context.workspaceId(), id));
  }
}
