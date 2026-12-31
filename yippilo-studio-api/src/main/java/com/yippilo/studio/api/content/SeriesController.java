package com.yippilo.studio.api.content;

import static com.yippilo.studio.api.content.ContentDtos.CreateSeriesRequest;
import static com.yippilo.studio.api.content.ContentDtos.SeriesResponse;
import static com.yippilo.studio.api.content.ContentDtos.UpdateSeriesRequest;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.content.SeriesService;
import com.yippilo.studio.domain.content.ContentSeries;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Content series CRUD endpoints with validation and user isolation (FR-CONT-001..005). */
@RestController
@RequestMapping("/api/v1/series")
@Tag(name = "Content")
public class SeriesController {

  private final SeriesService seriesService;
  private final UserContextResolver contextResolver;

  public SeriesController(SeriesService seriesService, UserContextResolver contextResolver) {
    this.seriesService = seriesService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List content series in the active user")
  public List<SeriesResponse> list(
      @org.springframework.web.bind.annotation.RequestParam(required = false) String mode,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return seriesService.listSeries(context.userId(), context.userId(), mode).stream()
        .map(SeriesResponse::from)
        .toList();
  }

  @PostMapping
  @Operation(summary = "Create a content series")
  public ResponseEntity<SeriesResponse> create(
      @Valid @RequestBody CreateSeriesRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    ContentSeries created =
        seriesService.createSeries(context.userId(), context.userId(), ContentDtos.toCommand(body));
    return ResponseEntity.created(URI.create("/api/v1/series/" + created.id()))
        .body(SeriesResponse.from(created));
  }

  @GetMapping("/{id}")
  @Operation(summary = "Series details")
  public SeriesResponse get(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return SeriesResponse.from(seriesService.getSeries(context.userId(), context.userId(), id));
  }

  @PutMapping("/{id}")
  @Operation(summary = "Update series configuration")
  public SeriesResponse update(
      @PathVariable UUID id,
      @Valid @RequestBody UpdateSeriesRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return SeriesResponse.from(
        seriesService.updateSeries(
            context.userId(), context.userId(), id, ContentDtos.toCommand(body)));
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "Delete a series (ADMIN only)")
  public ResponseEntity<Void> delete(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    seriesService.deleteSeries(context.userId(), context.userId(), id);
    return ResponseEntity.noContent().build();
  }
}
