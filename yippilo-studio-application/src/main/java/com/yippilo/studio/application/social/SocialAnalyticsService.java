package com.yippilo.studio.application.social;

import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.EngagementRepository;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.social.port.SocialPublishingProvider;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.EngagementMetrics;
import com.yippilo.studio.application.social.port.SocialPublishingProvider.SocialAccountCredentials;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.social.EngagementSnapshot;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.PublishingStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Workspace social analytics (FR-SOC-014, T056): polls provider-supported engagement metrics for
 * published posts into snapshots and builds an overview that distinguishes available, partial and
 * unavailable metrics (never fabricating numbers a provider does not report).
 */
public final class SocialAnalyticsService {

  /** Provider-neutral overview (OpenAPI AnalyticsOverview). */
  public record AnalyticsOverview(
      long totalViews,
      BigDecimal totalWatchTimeMinutes,
      BigDecimal publishSuccessRate,
      List<Map<String, Object>> audienceGrowth,
      List<Map<String, Object>> publishedPosts,
      String metricsAvailability) {}

  private final EngagementRepository engagementRepository;
  private final PublishingJobRepository jobRepository;
  private final SocialAccountRepository accountRepository;
  private final SocialAccountService accountService;
  private final List<SocialPublishingProvider> publishingProviders;
  private final WorkspaceService workspaceService;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final java.time.Clock clock;

  public SocialAnalyticsService(
      EngagementRepository engagementRepository,
      PublishingJobRepository jobRepository,
      SocialAccountRepository accountRepository,
      SocialAccountService accountService,
      List<SocialPublishingProvider> publishingProviders,
      WorkspaceService workspaceService,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      java.time.Clock clock) {
    this.engagementRepository = engagementRepository;
    this.jobRepository = jobRepository;
    this.accountRepository = accountRepository;
    this.accountService = accountService;
    this.publishingProviders = publishingProviders;
    this.workspaceService = workspaceService;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  /**
   * Captures a fresh engagement snapshot for every published job that has an external post id and a
   * connected account with a provider that supports engagement. Returns the number captured.
   */
  public int captureSnapshots(UUID workspaceId) {
    int captured = 0;
    for (PublishingJob job : engagementRepository.listPublishedByWorkspace(workspaceId)) {
      if (job.status() != PublishingStatus.PUBLISHED
          || job.externalPostId() == null
          || job.externalPostId().isBlank()) {
        continue;
      }
      Optional<SocialPublishingProvider> provider =
          publishingProviders.stream().filter(p -> p.platform() == job.platform()).findFirst();
      Optional<SocialAccount> account = accountRepository.findById(job.socialAccountId());
      if (provider.isEmpty() || account.isEmpty() || !account.get().isConnected(clock.instant())) {
        continue;
      }
      try {
        SocialPublishingProvider adapter = provider.get();
        Optional<EngagementMetrics> metrics =
            adapter.fetchEngagement(
                new SocialAccountCredentials(
                    accountService.accessToken(account.get()),
                    accountService.refreshTokenValue(account.get()),
                    account.get().externalAccountId()),
                job.externalPostId());
        if (metrics.isEmpty()) {
          continue;
        }
        EngagementMetrics m = metrics.get();
        transactions.inTransaction(() -> {
          engagementRepository.insert(
              new EngagementSnapshot(
                  idGenerator.nextId(),
                  workspaceId,
                  job.id(),
                  job.platform(),
                  m.views(),
                  m.watchMinutes(),
                  m.likes(),
                  m.comments(),
                  m.shares(),
                  clock.instant()));
          return null;
        });
        captured++;
      } catch (RuntimeException ignored) {
        // A provider failure skips this post; the next capture retries it.
      }
    }
    return captured;
  }

  /**
   * Builds the workspace analytics overview from stored snapshots and publishing outcomes.
   * Availability is PARTIAL when some published posts have no capturable metrics, UNAVAILABLE when
   * no provider-supported metrics exist yet, AVAILABLE when every published post has a snapshot.
   */
  public AnalyticsOverview overview(UUID actorUserId, UUID workspaceId) {
    SocialAccess.requireMember(workspaceService, workspaceId, actorUserId);
    List<PublishingJob> jobs = engagementRepository.listPublishedByWorkspace(workspaceId);
    List<PublishingJob> allJobs = jobRepository.listByWorkspace(workspaceId, null, 0, 200).items();
    long publishedCount = jobs.size();
    long succeeded = allJobs.stream().filter(j -> j.status() == PublishingStatus.PUBLISHED).count();
    long attempted =
        allJobs.stream()
            .filter(j ->
                j.status() == PublishingStatus.PUBLISHED
                    || j.status() == PublishingStatus.FAILED
                    || j.status() == PublishingStatus.PUBLISHING)
            .count();
    BigDecimal successRate =
        attempted == 0
            ? BigDecimal.ZERO
            : BigDecimal.valueOf(succeeded)
                .divide(BigDecimal.valueOf(attempted), 4, java.math.RoundingMode.HALF_UP);

    long totalViews = 0;
    BigDecimal totalWatch = BigDecimal.ZERO;
    boolean anyViews = false;
    boolean anyWatch = false;
    List<Map<String, Object>> publishedPosts = new ArrayList<>();
    long withSnapshot = 0;
    for (PublishingJob job : jobs) {
      Optional<EngagementSnapshot> latest = engagementRepository.findLatestForJob(job.id());
      Map<String, Object> post = new LinkedHashMap<>();
      post.put("jobId", job.id());
      post.put("platform", job.platform().name());
      post.put("externalPostId", job.externalPostId());
      post.put("title", job.title() == null ? "" : job.title());
      post.put("publishedAt", job.publishedAt());
      if (latest.isPresent()) {
        EngagementSnapshot snapshot = latest.get();
        withSnapshot++;
        post.put("views", snapshot.views());
        post.put("watchMinutes", snapshot.watchMinutes());
        post.put("likes", snapshot.likes());
        post.put("comments", snapshot.comments());
        post.put("shares", snapshot.shares());
        post.put("capturedAt", snapshot.capturedAt());
        if (snapshot.views() != null) {
          totalViews += snapshot.views();
          anyViews = true;
        }
        if (snapshot.watchMinutes() != null) {
          totalWatch = totalWatch.add(snapshot.watchMinutes());
          anyWatch = true;
        }
      } else {
        post.put("views", null);
        post.put("watchMinutes", null);
        post.put("likes", null);
        post.put("comments", null);
        post.put("shares", null);
      }
      publishedPosts.add(post);
    }
    String availability;
    if (publishedCount == 0 || withSnapshot == 0) {
      availability = "UNAVAILABLE";
    } else if (withSnapshot < publishedCount) {
      availability = "PARTIAL";
    } else {
      availability = "AVAILABLE";
    }
    if (!anyViews) {
      totalViews = 0;
    }
    if (!anyWatch) {
      totalWatch = BigDecimal.ZERO;
    }
    List<Map<String, Object>> audienceGrowth = new ArrayList<>();
    for (EngagementSnapshot snapshot : engagementRepository.listByWorkspace(workspaceId, 200)) {
      Map<String, Object> point = new LinkedHashMap<>();
      point.put("platform", snapshot.platform().name());
      point.put("views", snapshot.views());
      point.put("capturedAt", snapshot.capturedAt());
      audienceGrowth.add(point);
    }
    return new AnalyticsOverview(
        totalViews, totalWatch, successRate, audienceGrowth, publishedPosts, availability);
  }
}
