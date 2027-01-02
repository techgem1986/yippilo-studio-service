package com.yippilo.studio.api.admin;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.provider.billing.GoogleCloudBillingSettingsService;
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

/** Google Cloud billing access used for Gemini and Cloud Vision billing reports. */
@RestController
@RequestMapping("/api/v1/admin/google-cloud-billing")
@Tag(name = "Admin")
public class AdminCloudBillingController {

  /** The service account key is write-only; blank keeps the stored one. */
  public record SaveRequest(String serviceAccountJson, String exportTable) {
    @Override
    public String toString() {
      return "SaveRequest[serviceAccountJson=***, exportTable=" + exportTable + "]";
    }
  }

  private final GoogleCloudBillingSettingsService service;
  private final UserContextResolver contextResolver;

  public AdminCloudBillingController(
      GoogleCloudBillingSettingsService service, UserContextResolver contextResolver) {
    this.service = service;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "Masked Google Cloud billing setting (ADMIN)")
  public GoogleCloudBillingSettingsService.View get(
      Authentication authentication, HttpServletRequest request) {
    return service.get(admin(authentication, request).userId());
  }

  @PutMapping
  @Operation(summary = "Save the Google Cloud service account and billing export table (ADMIN)")
  public GoogleCloudBillingSettingsService.View save(
      @RequestBody SaveRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = admin(authentication, request);
    return service.save(
        context.userId(), context.userId(), body.serviceAccountJson(), body.exportTable());
  }

  @DeleteMapping
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Operation(summary = "Remove the Google Cloud billing setting (ADMIN)")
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
