package com.yippilo.studio.api.social;

import static com.yippilo.studio.api.social.SocialDtos.ConnectAccountRequest;
import static com.yippilo.studio.api.social.SocialDtos.MediaDeliveryConfigResponse;
import static com.yippilo.studio.api.social.SocialDtos.MediaDeliveryRequest;
import static com.yippilo.studio.api.social.SocialDtos.OAuthAppRequest;
import static com.yippilo.studio.api.social.SocialDtos.OAuthAppResponse;
import static com.yippilo.studio.api.social.SocialDtos.OAuthStartResponse;
import static com.yippilo.studio.api.social.SocialDtos.PlatformReadinessResponse;
import static com.yippilo.studio.api.social.SocialDtos.SocialAccountResponse;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.social.MediaDeliveryService;
import com.yippilo.studio.application.social.SocialAccountService;
import com.yippilo.studio.application.social.SocialOAuthAppService;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Social account OAuth and media-delivery endpoints (FR-SOC-001/004/007/010/011). */
@RestController
@RequestMapping("/api/v1/social")
@Tag(name = "Social")
public class SocialController {

  private static final Logger log = LoggerFactory.getLogger(SocialController.class);

  private final SocialAccountService accountService;
  private final SocialOAuthAppService oauthAppService;
  private final MediaDeliveryService mediaDeliveryService;
  private final WorkspaceContextResolver contextResolver;
  private final String frontendBaseUrl;

  public SocialController(
      SocialAccountService accountService,
      SocialOAuthAppService oauthAppService,
      MediaDeliveryService mediaDeliveryService,
      WorkspaceContextResolver contextResolver,
      @Value("${yippilo.social.frontend-base-url:http://localhost:3000}") String frontendBaseUrl) {
    this.accountService = accountService;
    this.oauthAppService = oauthAppService;
    this.mediaDeliveryService = mediaDeliveryService;
    this.contextResolver = contextResolver;
    this.frontendBaseUrl = frontendBaseUrl;
  }

  @GetMapping("/accounts")
  @Operation(summary = "List connected accounts with token status")
  public List<SocialAccountResponse> accounts(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return accountService.list(context.userId(), context.workspaceId()).stream()
        .map(SocialAccountResponse::from)
        .toList();
  }

  @GetMapping("/platforms")
  @Operation(summary = "OAuth readiness per platform for the connect onboarding")
  public List<PlatformReadinessResponse> platforms() {
    return accountService.platformReadiness().stream()
        .map(PlatformReadinessResponse::from)
        .toList();
  }

  @GetMapping("/oauth-apps")
  @Operation(summary = "List platform OAuth app settings (masked, ADMIN)")
  public List<OAuthAppResponse> oauthApps(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return oauthAppService.list(context.userId(), context.workspaceId()).stream()
        .map(OAuthAppResponse::from)
        .toList();
  }

  /** Stores the platform-wide Google/Meta app credentials once so every tenant can just connect. */
  @PutMapping("/oauth-apps/{provider}")
  @Operation(summary = "Configure the platform OAuth app for a provider (ADMIN, write-only secret)")
  public OAuthAppResponse saveOAuthApp(
      @PathVariable String provider,
      @RequestBody OAuthAppRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return OAuthAppResponse.from(
        oauthAppService.save(
            context.userId(),
            context.workspaceId(),
            provider,
            body.clientId(),
            body.clientSecret()));
  }

  @DeleteMapping("/oauth-apps/{provider}")
  @Operation(summary = "Remove the stored OAuth app for a provider (ADMIN)")
  public List<OAuthAppResponse> clearOAuthApp(
      @PathVariable String provider, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return oauthAppService.clear(context.userId(), context.workspaceId(), provider).stream()
        .map(OAuthAppResponse::from)
        .toList();
  }

  @PostMapping("/{platform}/connect")
  @Operation(summary = "Start OAuth 2.0 redirect with state/PKCE")
  public OAuthStartResponse connect(
      @PathVariable String platform,
      @RequestBody(required = false) ConnectAccountRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return OAuthStartResponse.from(
        accountService.startConnect(
            context.userId(),
            context.workspaceId(),
            parsePlatform(platform),
            body == null ? null : body.accountName()));
  }

  /**
   * OAuth callback: public (no session; the OAuth state is the one-time credential). Redirects back
   * to the SPA accounts page with the result.
   */
  @GetMapping("/{platform}/callback")
  @Operation(summary = "OAuth callback (state validated, tokens encrypted, eligibility checked)")
  public ResponseEntity<Void> callback(
      @PathVariable String platform,
      @RequestParam(required = false) String code,
      @RequestParam String state,
      @RequestParam(required = false) String error) {
    SocialPlatform parsed = parsePlatform(platform);
    if (error != null && !error.isBlank()) {
      return redirect(
          "error=" + (error.contains("access_denied") ? "access_denied" : "oauth_failed"));
    }
    try {
      SocialAccount account = accountService.completeCallback(parsed, code, state);
      return redirect("connected=" + account.id());
    } catch (ApplicationException exception) {
      // The SPA only receives the error code; log the provider's reason (never a token) so the
      // operator can see why the account lookup/consent failed.
      log.warn(
          "OAuth callback failed for {}: {} — {}",
          parsed.wire(),
          exception.code(),
          exception.getMessage());
      return redirect("error=" + exception.code().toLowerCase(java.util.Locale.ROOT));
    }
  }

  @PostMapping("/accounts/{id}/reconnect")
  @Operation(summary = "Refresh an expired authorization")
  public SocialAccountResponse reconnect(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return SocialAccountResponse.from(
        accountService.reconnect(context.userId(), context.workspaceId(), id));
  }

  @DeleteMapping("/accounts/{id}")
  @Operation(summary = "Disconnect an account and revoke stored tokens")
  public ResponseEntity<Void> disconnect(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    accountService.disconnect(context.userId(), context.workspaceId(), id);
    return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
  }

  @GetMapping("/media-delivery")
  @Operation(summary = "Current media-delivery configuration and readiness")
  public MediaDeliveryConfigResponse mediaDelivery(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return MediaDeliveryConfigResponse.from(
        mediaDeliveryService.get(context.userId(), context.workspaceId()));
  }

  @PutMapping("/media-delivery")
  @Operation(summary = "Configure direct public HTTPS, temporary signed hosting or hosted relay")
  public MediaDeliveryConfigResponse updateMediaDelivery(
      @RequestBody MediaDeliveryRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return MediaDeliveryConfigResponse.from(
        mediaDeliveryService.update(
            context.userId(),
            context.workspaceId(),
            body.mode(),
            body.publicBaseUrl(),
            body.signedUrlTtlSeconds()));
  }

  private ResponseEntity<Void> redirect(String query) {
    return ResponseEntity.status(HttpStatus.FOUND)
        .location(URI.create(frontendBaseUrl + "/platforms?" + query))
        .build();
  }

  private static SocialPlatform parsePlatform(String value) {
    return SocialPlatform.parse(value)
        .orElseThrow(() ->
            ApplicationException.validation(
                "INVALID_PLATFORM", "platform must be youtube, facebook or instagram."));
  }
}
