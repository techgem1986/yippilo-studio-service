package com.yippilo.studio.api.content;

import static com.yippilo.studio.api.content.ContentDtos.NicheRequest;
import static com.yippilo.studio.api.content.ContentDtos.NicheResponse;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.content.SeriesService;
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

/** User custom niche endpoints (FR-CONT-002). */
@RestController
@RequestMapping("/api/v1/niches")
@Tag(name = "Content")
public class NicheController {

  private final SeriesService seriesService;
  private final UserContextResolver contextResolver;

  public NicheController(SeriesService seriesService, UserContextResolver contextResolver) {
    this.seriesService = seriesService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List custom niches")
  public List<NicheResponse> list(Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return seriesService.listNiches(context.userId(), context.userId()).stream()
        .map(NicheResponse::from)
        .toList();
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(summary = "Create a custom niche")
  public NicheResponse create(
      @Valid @RequestBody NicheRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return NicheResponse.from(
        seriesService.createNiche(
            context.userId(), context.userId(), body.name(), body.description()));
  }
}
