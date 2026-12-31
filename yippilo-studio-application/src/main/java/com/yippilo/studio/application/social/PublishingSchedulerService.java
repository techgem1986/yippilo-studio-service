package com.yippilo.studio.application.social;

import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.domain.social.PublishingStatus;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Scheduler entry point for publishing (T054/T056): publishes SCHEDULED jobs whose time arrived and
 * captures engagement snapshots for published posts. Runs on the worker/local role on a bounded
 * interval; each user is processed independently so a single failure cannot block others.
 */
public final class PublishingSchedulerService {

  /** Summary of one scheduler tick. */
  public record TickResult(int published, int failed, int snapshots) {}

  private final PublishingJobService publishingJobService;
  private final SocialAnalyticsService analyticsService;
  private final PublishingJobRepository jobRepository;
  private final SocialAccountRepository accountRepository;
  private final Clock clock;

  public PublishingSchedulerService(
      PublishingJobService publishingJobService,
      SocialAnalyticsService analyticsService,
      PublishingJobRepository jobRepository,
      SocialAccountRepository accountRepository,
      Clock clock) {
    this.publishingJobService = publishingJobService;
    this.analyticsService = analyticsService;
    this.jobRepository = jobRepository;
    this.accountRepository = accountRepository;
    this.clock = clock;
  }

  /** Publishes due jobs and captures engagement snapshots for every user with published posts. */
  public TickResult tick() {
    int published = 0;
    int failed = 0;
    for (PublishingJobService.PublishOutcome outcome : publishingJobService.publishDue()) {
      if (outcome.published()) {
        published++;
      } else {
        failed++;
      }
    }
    int snapshots = 0;
    Set<UUID> users = new HashSet<>();
    for (PublishingStatus status : List.of(PublishingStatus.PUBLISHED, PublishingStatus.FAILED)) {
      users.addAll(jobRepository.distinctUserIdsByStatus(status));
    }
    for (UUID userId : users) {
      try {
        snapshots += analyticsService.captureSnapshots(userId);
      } catch (RuntimeException ignored) {
        // Engagement capture is best effort; the next tick retries.
      }
    }
    return new TickResult(published, failed, snapshots);
  }

  /** Marks expired authorizations across all users so publishing pauses with a clear status. */
  public int reconcileExpiredAccounts() {
    return accountRepository.markExpired(clock.instant());
  }
}
