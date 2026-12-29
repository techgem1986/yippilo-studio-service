package com.yippilo.studio.boot.config;

import com.yippilo.studio.adapters.social.FacebookPublishingAdapter;
import com.yippilo.studio.adapters.social.GoogleOAuthProvider;
import com.yippilo.studio.adapters.social.HttpMediaDeliveryAdapter;
import com.yippilo.studio.adapters.social.InstagramPublishingAdapter;
import com.yippilo.studio.adapters.social.MetaOAuthProvider;
import com.yippilo.studio.adapters.social.SocialHttpTransport;
import com.yippilo.studio.adapters.social.YouTubePublishingAdapter;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.MediaDeliveryService;
import com.yippilo.studio.application.social.OAuthStateService;
import com.yippilo.studio.application.social.PublishingJobService;
import com.yippilo.studio.application.social.PublishingSchedulerService;
import com.yippilo.studio.application.social.SocialAccountService;
import com.yippilo.studio.application.social.SocialAnalyticsService;
import com.yippilo.studio.application.social.SocialOAuthAppService;
import com.yippilo.studio.application.social.SocialTokenCipher;
import com.yippilo.studio.application.social.port.EngagementRepository;
import com.yippilo.studio.application.social.port.MediaDeliveryConfigRepository;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.application.social.port.OAuthAppCredentials;
import com.yippilo.studio.application.social.port.PublishingAttemptRepository;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.social.port.SocialOAuthAppRepository;
import com.yippilo.studio.application.social.port.SocialOAuthCredentialSource;
import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.application.social.port.SocialPublishingProvider;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.application.workspace.WorkspaceService;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires social accounts, publishing jobs, media delivery and analytics to adapter ports. */
@Configuration
public class SocialConfiguration {

  @Bean
  public SocialHttpTransport socialHttpTransport() {
    return new SocialHttpTransport();
  }

  @Bean
  public SocialTokenCipher socialTokenCipher(SecretCipher secretCipher) {
    return new SocialTokenCipher(secretCipher);
  }

  @Bean
  public OAuthStateService oauthStateService(
      SocialAccountRepository accountRepository, IdGenerator idGenerator, Clock clock) {
    return new OAuthStateService(accountRepository, idGenerator, clock);
  }

  // ---- OAuth providers ----

  /**
   * Deployment-level OAuth app credentials (environment variables). When present they take
   * precedence over the admin-managed app settings, so a hosted deployment can lock the platform
   * OAuth app and tenants cannot change it.
   */
  @Bean
  public SocialOAuthCredentialSource socialOAuthCredentialSource(SocialProperties properties) {
    return provider -> {
      SocialProperties.Google google = properties.getGoogle();
      SocialProperties.Meta meta = properties.getMeta();
      OAuthAppCredentials credentials =
          switch (provider) {
            case "google" ->
                new OAuthAppCredentials(google.getClientId(), google.getClientSecret());
            case "meta" -> new OAuthAppCredentials(meta.getClientId(), meta.getClientSecret());
            default -> null;
          };
      return Optional.ofNullable(credentials).filter(OAuthAppCredentials::complete);
    };
  }

  @Bean
  public SocialOAuthAppService socialOAuthAppService(
      SocialOAuthAppRepository appRepository,
      SocialOAuthCredentialSource environmentCredentials,
      SecretCipher secretCipher,
      WorkspaceService workspaceService,
      TransactionRunner transactions,
      AuditPort auditPort,
      Clock clock) {
    return new SocialOAuthAppService(
        appRepository,
        environmentCredentials,
        secretCipher,
        workspaceService,
        transactions,
        auditPort,
        clock);
  }

  @Bean
  public SocialOAuthProvider googleOAuthProvider(
      SocialProperties properties, SocialHttpTransport transport, SocialOAuthAppService oauthApps) {
    SocialProperties.Google google = properties.getGoogle();
    return new GoogleOAuthProvider(
        new GoogleOAuthProvider.Settings(
            google.getAuthBaseUrl(),
            google.getTokenBaseUrl(),
            google.getApiBaseUrl(),
            google.getScopes(),
            () -> oauthApps.effectiveCredentials("google"),
            () -> oauthApps.credentialSource("google")),
        transport);
  }

  @Bean
  public SocialOAuthProvider metaOAuthProvider(
      SocialProperties properties, SocialHttpTransport transport, SocialOAuthAppService oauthApps) {
    SocialProperties.Meta meta = properties.getMeta();
    return new MetaOAuthProvider(
        new MetaOAuthProvider.Settings(
            meta.getAuthBaseUrl(),
            meta.getGraphBaseUrl(),
            meta.getApiVersion(),
            () -> oauthApps.effectiveCredentials("meta"),
            () -> oauthApps.credentialSource("meta"),
            meta.isInstagramInsights()),
        transport);
  }

  // ---- publishing adapters and media delivery ----

  @Bean
  public SocialPublishingProvider youTubePublishingAdapter(
      SocialProperties properties, SocialHttpTransport transport) {
    return new YouTubePublishingAdapter(
        new YouTubePublishingAdapter.Settings(properties.getGoogle().getApiBaseUrl(), 0),
        transport);
  }

  @Bean
  public SocialPublishingProvider facebookPublishingAdapter(
      SocialProperties properties, SocialHttpTransport transport) {
    return new FacebookPublishingAdapter(
        new FacebookPublishingAdapter.Settings(
            properties.getMeta().getGraphBaseUrl(), properties.getMeta().getApiVersion()),
        transport);
  }

  @Bean
  public SocialPublishingProvider instagramPublishingAdapter(
      SocialProperties properties, SocialHttpTransport transport) {
    return new InstagramPublishingAdapter(
        new InstagramPublishingAdapter.Settings(
            properties.getMeta().getGraphBaseUrl(),
            properties.getMeta().getApiVersion(),
            properties.getInstagram().getStatusPolls(),
            properties.getInstagram().getPollDelayMs()),
        transport);
  }

  @Bean
  public MediaDeliveryPort mediaDeliveryPort(
      ObjectStoragePort objectStoragePort,
      SocialHttpTransport transport,
      SocialProperties properties) {
    return new HttpMediaDeliveryAdapter(
        objectStoragePort,
        transport,
        new HttpMediaDeliveryAdapter.Settings(properties.getRelayBaseUrl()));
  }

  @Bean
  public SocialAccountService socialAccountService(
      SocialAccountRepository accountRepository,
      OAuthStateService oauthStateService,
      SocialTokenCipher tokenCipher,
      List<SocialOAuthProvider> oauthProviders,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock,
      SocialProperties properties) {
    return new SocialAccountService(
        accountRepository,
        oauthStateService,
        tokenCipher,
        oauthProviders,
        workspaceService,
        auditPort,
        transactions,
        idGenerator,
        clock,
        properties.getOauthCallbackBaseUrl());
  }

  @Bean
  public MediaDeliveryService mediaDeliveryService(
      MediaDeliveryConfigRepository configRepository,
      MediaDeliveryPort mediaDeliveryPort,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock) {
    return new MediaDeliveryService(
        configRepository, mediaDeliveryPort, workspaceService, auditPort, transactions, clock);
  }

  @Bean
  public PublishingJobService publishingJobService(
      PublishingJobRepository jobRepository,
      PublishingAttemptRepository attemptRepository,
      SocialAccountRepository accountRepository,
      VideoProjectRepository projectRepository,
      VideoRenderRepository renderRepository,
      EngagementRepository engagementRepository,
      SocialAccountService accountService,
      MediaDeliveryService mediaDeliveryService,
      List<SocialPublishingProvider> publishingProviders,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new PublishingJobService(
        jobRepository,
        attemptRepository,
        accountRepository,
        projectRepository,
        renderRepository,
        engagementRepository,
        accountService,
        mediaDeliveryService,
        publishingProviders,
        workspaceService,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  @Bean
  public SocialAnalyticsService socialAnalyticsService(
      EngagementRepository engagementRepository,
      PublishingJobRepository jobRepository,
      SocialAccountRepository accountRepository,
      SocialAccountService accountService,
      List<SocialPublishingProvider> publishingProviders,
      WorkspaceService workspaceService,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new SocialAnalyticsService(
        engagementRepository,
        jobRepository,
        accountRepository,
        accountService,
        publishingProviders,
        workspaceService,
        transactions,
        idGenerator,
        clock);
  }

  @Bean
  public PublishingSchedulerService publishingSchedulerService(
      PublishingJobService publishingJobService,
      SocialAnalyticsService socialAnalyticsService,
      PublishingJobRepository jobRepository,
      SocialAccountRepository accountRepository,
      WorkspaceService workspaceService,
      Clock clock) {
    return new PublishingSchedulerService(
        publishingJobService,
        socialAnalyticsService,
        jobRepository,
        accountRepository,
        workspaceService,
        clock);
  }

  /**
   * Bounded scheduler loop for the worker/local role: publishes due jobs, reconciles expired
   * authorizations and captures engagement snapshots on the configured interval. Not started in the
   * api role or in tests (tests call the scheduler service directly for deterministic ticks).
   */
  @Bean
  public SmartLifecycle publishingSchedulerLoop(
      PublishingSchedulerService schedulerService,
      SocialProperties properties,
      org.springframework.core.env.Environment environment) {
    Logger log = LoggerFactory.getLogger(PublishingSchedulerLoop.class);
    boolean enabled =
        environment.acceptsProfiles(org.springframework.core.env.Profiles.of("worker", "local"));
    return new PublishingSchedulerLoop(
        enabled ? schedulerService : null, properties.getPublishPollIntervalMs(), log);
  }

  /** Simple daemon-thread scheduler loop with graceful stop. */
  static final class PublishingSchedulerLoop implements SmartLifecycle {
    private final PublishingSchedulerService schedulerService;
    private final long intervalMs;
    private final Logger log;
    private volatile boolean running;
    private volatile Thread thread;

    PublishingSchedulerLoop(
        PublishingSchedulerService schedulerService, long intervalMs, Logger log) {
      this.schedulerService = schedulerService;
      this.intervalMs = Math.max(1000L, intervalMs);
      this.log = log;
    }

    @Override
    public void start() {
      if (running || schedulerService == null) {
        return;
      }
      running = true;
      thread =
          new Thread(
              () -> {
                while (running) {
                  try {
                    PublishingSchedulerService.TickResult result = schedulerService.tick();
                    if (result.published() > 0 || result.failed() > 0 || result.snapshots() > 0) {
                      log.info(
                          "Publishing tick: {} published, {} failed, {} snapshots",
                          result.published(),
                          result.failed(),
                          result.snapshots());
                    }
                    schedulerService.reconcileExpiredAccounts();
                  } catch (RuntimeException exception) {
                    log.warn("Publishing scheduler tick failed: {}", exception.getMessage());
                  }
                  try {
                    Thread.sleep(intervalMs);
                  } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return;
                  }
                }
              },
              "yippilo-publishing-scheduler");
      thread.setDaemon(true);
      thread.start();
    }

    @Override
    public void stop() {
      running = false;
      Thread current = thread;
      if (current != null) {
        current.interrupt();
      }
    }

    @Override
    public boolean isRunning() {
      return running;
    }
  }
}
