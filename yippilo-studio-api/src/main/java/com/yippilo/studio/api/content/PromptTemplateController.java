package com.yippilo.studio.api.content;

import static com.yippilo.studio.api.content.ContentDtos.PromptTemplateRequest;
import static com.yippilo.studio.api.content.ContentDtos.PromptTemplateResponse;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.content.PromptTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Versioned prompt template endpoints (FR-CONT-011). */
@RestController
@RequestMapping("/api/v1/prompt-templates")
@Tag(name = "Content")
public class PromptTemplateController {

  private final PromptTemplateService promptTemplateService;
  private final WorkspaceContextResolver contextResolver;

  public PromptTemplateController(
      PromptTemplateService promptTemplateService, WorkspaceContextResolver contextResolver) {
    this.promptTemplateService = promptTemplateService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List prompt templates with their active content and versions")
  public List<PromptTemplateResponse> list(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return promptTemplateService.list(context.userId(), context.workspaceId()).stream()
        .map(PromptTemplateResponse::from)
        .toList();
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(summary = "Create a prompt template or append a new active version")
  public PromptTemplateResponse create(
      @Valid @RequestBody PromptTemplateRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return PromptTemplateResponse.from(
        promptTemplateService.createOrVersion(
            context.userId(),
            context.workspaceId(),
            body.templateKey(),
            body.kind(),
            body.content()));
  }
}
