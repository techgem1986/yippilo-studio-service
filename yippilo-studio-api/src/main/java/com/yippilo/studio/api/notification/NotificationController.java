package com.yippilo.studio.api.notification;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.notification.NotificationService;
import com.yippilo.studio.domain.notification.Notification;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Persisted workspace notifications (FR-AUTO-012). */
@RestController
@RequestMapping("/api/v1/notifications")
@Tag(name = "System")
public class NotificationController {

  /** Notification as exposed to the UI (OpenAPI Notification). */
  public record NotificationResponse(
      UUID id, String level, String title, String body, boolean read, Instant createdAt) {

    public static NotificationResponse from(Notification notification) {
      return new NotificationResponse(
          notification.id(),
          notification.level().name(),
          notification.title(),
          notification.body(),
          notification.read(),
          notification.createdAt());
    }
  }

  private final NotificationService notificationService;
  private final WorkspaceContextResolver contextResolver;

  public NotificationController(
      NotificationService notificationService, WorkspaceContextResolver contextResolver) {
    this.notificationService = notificationService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List persisted notifications")
  public List<NotificationResponse> list(
      @RequestParam(defaultValue = "false") boolean unreadOnly,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return notificationService.list(context.userId(), context.workspaceId(), unreadOnly).stream()
        .map(NotificationResponse::from)
        .toList();
  }

  @PostMapping("/read-all")
  @Operation(summary = "Mark all notifications read")
  public ResponseEntity<Void> markAllRead(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    notificationService.markAllRead(context.userId(), context.workspaceId());
    return ResponseEntity.noContent().build();
  }
}
