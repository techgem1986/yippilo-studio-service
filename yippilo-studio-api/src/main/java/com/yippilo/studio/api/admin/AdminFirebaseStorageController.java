package com.yippilo.studio.api.admin;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.social.FirebaseStorageSettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Firebase Storage used to stage videos for Instagram and Facebook publishing. */
@RestController
@RequestMapping("/api/v1/admin/firebase-storage")
@Tag(name = "Admin")
public class AdminFirebaseStorageController {

  /** The service account key is write-only; blank keeps the stored one. */
  public record SaveRequest(String serviceAccountJson, String bucket) {
    @Override
    public String toString() {
      return "SaveRequest[serviceAccountJson=***, bucket=" + bucket + "]";
    }
  }

  private final FirebaseStorageSettingsService service;
  private final UserContextResolver contextResolver;

  public AdminFirebaseStorageController(
      FirebaseStorageSettingsService service, UserContextResolver contextResolver) {
    this.service = service;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "Masked Firebase Storage setting (ADMIN)")
  public FirebaseStorageSettingsService.View get(
      Authentication authentication, HttpServletRequest request) {
    return service.get(admin(authentication, request).userId());
  }

  @PutMapping
  @Operation(summary = "Save the Firebase service account and staging bucket (ADMIN)")
  public FirebaseStorageSettingsService.View save(
      @RequestBody SaveRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = admin(authentication, request);
    return service.save(
        context.userId(), context.userId(), body.serviceAccountJson(), body.bucket());
  }

  @DeleteMapping
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Operation(summary = "Remove the Firebase Storage setting (ADMIN)")
  public void clear(Authentication authentication, HttpServletRequest request) {
    UserContext context = admin(authentication, request);
    service.clear(context.userId(), context.userId());
  }

  private UserContext admin(Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return context;
  }
}
