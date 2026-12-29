package com.yippilo.studio.api.social;

import com.yippilo.studio.application.social.MediaDeliveryService;
import com.yippilo.studio.application.social.SocialAccountService;
import com.yippilo.studio.application.social.SocialAnalyticsService;
import com.yippilo.studio.application.social.SocialOAuthAppService;
import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import com.yippilo.studio.domain.social.SocialAccount;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request/response DTOs for social accounts, media delivery and analytics (OpenAPI Social). */
public final class SocialDtos {

  private SocialDtos() {}

  public record SocialAccountResponse(
      UUID id,
      UUID workspaceId,
      String platform,
      String externalAccountId,
      String accountName,
      String accountType,
      String authorizationStatus,
      Instant tokenExpiresAt,
      List<String> scopes,
      String lastError,
      Instant createdAt) {

    public static SocialAccountResponse from(SocialAccount account) {
      return new SocialAccountResponse(
          account.id(),
          account.workspaceId(),
          account.platform().name(),
          account.externalAccountId(),
          account.accountName(),
          account.accountType(),
          account.authorizationStatus().name(),
          account.tokenExpiresAt(),
          account.scopes(),
          account.lastError(),
          account.createdAt());
    }
  }

  public record ConnectAccountRequest(String mode, String accountName) {}

  /** OAuth readiness per platform for the connect onboarding (no secrets). */
  public record PlatformReadinessResponse(
      String platform,
      String provider,
      boolean configured,
      String credentialSource,
      String redirectUri,
      String authorizationEndpoint,
      List<String> scopes) {

    public static PlatformReadinessResponse from(SocialAccountService.PlatformReadiness readiness) {
      return new PlatformReadinessResponse(
          readiness.platform().name(),
          readiness.provider(),
          readiness.configured(),
          readiness.credentialSource(),
          readiness.redirectUri(),
          readiness.authorizationEndpoint(),
          readiness.scopes());
    }
  }

  /** Platform OAuth app settings: the client secret is write-only and never returned. */
  public record OAuthAppResponse(
      String provider,
      String clientId,
      boolean secretConfigured,
      String source,
      Instant updatedAt) {

    public static OAuthAppResponse from(SocialOAuthAppService.OAuthAppView view) {
      return new OAuthAppResponse(
          view.provider(),
          view.clientId(),
          view.secretConfigured(),
          view.source(),
          view.updatedAt());
    }
  }

  public record OAuthAppRequest(String clientId, String clientSecret) {}

  public record OAuthStartResponse(
      String platform, String authorizationUrl, Instant stateExpiresAt, List<String> scopes) {

    public static OAuthStartResponse from(SocialAccountService.OAuthStart start) {
      return new OAuthStartResponse(
          start.platform().name(),
          start.authorizationUrl(),
          start.stateExpiresAt(),
          start.scopes());
    }
  }

  public record MediaDeliveryConfigResponse(
      String mode,
      String publicBaseUrl,
      int signedUrlTtlSeconds,
      Instant reachabilityVerifiedAt,
      boolean ready,
      String detail) {

    public static MediaDeliveryConfigResponse from(MediaDeliveryService.DeliveryView view) {
      MediaDeliveryConfig config = view.config();
      return new MediaDeliveryConfigResponse(
          config.mode().name(),
          config.publicBaseUrl(),
          config.signedUrlTtlSeconds(),
          config.reachabilityVerifiedAt(),
          view.ready(),
          view.detail());
    }
  }

  public record MediaDeliveryRequest(
      String mode, String publicBaseUrl, Integer signedUrlTtlSeconds) {}

  public record AnalyticsOverviewResponse(
      long totalViews,
      BigDecimal totalWatchTimeMinutes,
      BigDecimal publishSuccessRate,
      List<Map<String, Object>> audienceGrowth,
      List<Map<String, Object>> publishedPosts,
      String metricsAvailability) {

    public static AnalyticsOverviewResponse from(SocialAnalyticsService.AnalyticsOverview o) {
      return new AnalyticsOverviewResponse(
          o.totalViews(),
          o.totalWatchTimeMinutes(),
          o.publishSuccessRate(),
          o.audienceGrowth(),
          o.publishedPosts(),
          o.metricsAvailability());
    }
  }
}
