package com.yippilo.studio.boot.config;

import com.yippilo.studio.adapters.social.FacebookPublishingAdapter;
import com.yippilo.studio.adapters.social.GoogleOAuthProvider;
import com.yippilo.studio.adapters.social.HttpMediaDeliveryAdapter;
import com.yippilo.studio.adapters.social.InstagramPublishingAdapter;
import com.yippilo.studio.adapters.social.MetaOAuthProvider;
import com.yippilo.studio.adapters.social.SocialHttpTransport;
import com.yippilo.studio.adapters.social.YouTubePublishingAdapter;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.MediaDeliveryService;
import com.yippilo.studio.application.social.MediaRelayService;
import com.yippilo.studio.application.social.OAuthStateService;
import com.yippilo.studio.application.social.PublishMetadataService;
import com.yippilo.studio.application.social.PublishNowService;
import com.yippilo.studio.application.social.PublishingJobService;
import com.yippilo.studio.application.social.PublishingSchedulerService;
import com.yippilo.studio.application.social.SocialAccountService;
import com.yippilo.studio.application.social.SocialAnalyticsService;
import com.yippilo.studio.application.social.SocialOAuthAppService;
import com.yippilo.studio.application.social.SocialTokenCipher;
import com.yippilo.studio.application.social.SocialTokenScopeMigrationService;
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
import com.yippilo.studio.application.video.RenderQualityGate;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/** Wires social accounts, publishing jobs, media delivery and analytics to adapter ports. */
@Configuration
public class SocialConfiguration {

  private static final Logger log = LoggerFactory.getLogger(SocialConfiguration.class);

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
      AdminGuard adminGuard,
      TransactionRunner transactions,
      AuditPort auditPort,
      Clock clock) {
    return new SocialOAuthAppService(
        appRepository,
        environmentCredentials,
        secretCipher,
        adminGuard,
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
  public MediaRelayService mediaRelayService(SecretCipher secretCipher, Clock clock) {
    return new MediaRelayService(secretCipher, clock);
  }

  @Bean
  public MediaDeliveryPort mediaDeliveryPort(
      ObjectStoragePort objectStoragePort,
      SocialHttpTransport transport,
      SocialProperties properties,
      MediaRelayService mediaRelayService) {
    // The relay serves media from the API's own public origin: an explicit relay base URL wins,
    // otherwise the OAuth callback base URL is reused (one public exposure of the API then covers
    // OAuth callbacks and media publishing).
    String relayBaseUrl =
        properties.getRelayBaseUrl() == null || properties.getRelayBaseUrl().isBlank()
            ? properties.getOauthCallbackBaseUrl()
            : properties.getRelayBaseUrl();
    return new HttpMediaDeliveryAdapter(
        objectStoragePort,
        transport,
        new HttpMediaDeliveryAdapter.Settings(relayBaseUrl),
        mediaRelayService);
  }

  @Bean
  public SocialAccountService socialAccountService(
      SocialAccountRepository accountRepository,
      OAuthStateService oauthStateService,
      SocialTokenCipher tokenCipher,
      List<SocialOAuthProvider> oauthProviders,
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
      AdminGuard adminGuard,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock) {
    return new MediaDeliveryService(
        configRepository, mediaDeliveryPort, adminGuard, auditPort, transactions, clock);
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
      RenderQualityGate qualityGate,
      com.yippilo.studio.application.video.port.QualityOverrideRepository qualityOverrides,
      List<SocialPublishingProvider> publishingProviders,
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
        qualityGate,
        qualityOverrides,
        publishingProviders,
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
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new SocialAnalyticsService(
        engagementRepository,
        jobRepository,
        accountRepository,
        accountService,
        publishingProviders,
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
      Clock clock) {
    return new PublishingSchedulerService(
        publishingJobService, socialAnalyticsService, jobRepository, accountRepository, clock);
  }

  /**
   * Bounded scheduler loop for the worker/local role: publishes due jobs, reconciles expired
   * authorizations, purges spent OAuth states and captures engagement snapshots on the configured
   * interval. Not started in the api role or in tests (tests call the scheduler service directly
   * for deterministic ticks).
   */
  @Bean
  public SmartLifecycle publishingSchedulerLoop(
      PublishingSchedulerService schedulerService,
      OAuthStateService oauthStateService,
      SocialProperties properties,
      org.springframework.core.env.Environment environment) {
    Logger log = LoggerFactory.getLogger(PublishingSchedulerLoop.class);
    boolean enabled =
        environment.acceptsProfiles(org.springframework.core.env.Profiles.of("worker", "local"));
    return new PublishingSchedulerLoop(
        enabled ? schedulerService : null,
        oauthStateService,
        properties.getPublishPollIntervalMs(),
        log);
  }

  /** Simple daemon-thread scheduler loop with graceful stop. */
  static final class PublishingSchedulerLoop implements SmartLifecycle {
    private final PublishingSchedulerService schedulerService;
    private final OAuthStateService oauthStateService;
    private final long intervalMs;
    private final Logger log;
    private volatile boolean running;
    private volatile Thread thread;

    PublishingSchedulerLoop(
        PublishingSchedulerService schedulerService,
        OAuthStateService oauthStateService,
        long intervalMs,
        Logger log) {
      this.schedulerService = schedulerService;
      this.oauthStateService = oauthStateService;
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
                    int purged = oauthStateService.purgeExpired();
                    if (purged > 0) {
                      log.info("Purged {} spent OAuth states", purged);
                    }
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

  @Bean
  public PublishMetadataService publishMetadataService(ScriptService scriptService) {
    return new PublishMetadataService(scriptService);
  }

  @Bean
  public PublishNowService publishNowService(
      VideoProjectRepository projectRepository,
      SocialAccountRepository accountRepository,
      PublishingJobService publishingJobService,
      PublishMetadataService publishMetadataService,
      Clock clock) {
    return new PublishNowService(
        projectRepository, accountRepository, publishingJobService, publishMetadataService, clock);
  }

  @Bean
  public SocialTokenScopeMigrationService socialTokenScopeMigrationService(
      SocialAccountRepository accountRepository, SocialTokenCipher tokenCipher, Clock clock) {
    return new SocialTokenScopeMigrationService(accountRepository, tokenCipher, clock);
  }

  /** Re-encrypts legacy workspace-bound social tokens to the account AAD once at startup (V020). */
  @Bean
  @Order(4)
  public ApplicationRunner socialTokenScopeMigrationRunner(
      SocialTokenScopeMigrationService migrationService) {
    return args -> {
      try {
        SocialTokenScopeMigrationService.MigrationResult result =
            migrationService.migrateLegacyScopes();
        if (result.migrated() > 0 || result.failed() > 0) {
          log.info(
              "Re-encrypted {} legacy-scoped social tokens ({} skipped, {} failed)",
              result.migrated(),
              result.skipped(),
              result.failed());
        }
      } catch (RuntimeException exception) {
        log.warn("Legacy social token scope migration skipped: {}", exception.getMessage());
      }
    };
  }
}
