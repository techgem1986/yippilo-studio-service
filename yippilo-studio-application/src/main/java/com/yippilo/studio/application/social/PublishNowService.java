package com.yippilo.studio.application.social;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.video.VideoProject;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One-time "publish now" (persona 1, journey step 8): publishes an existing video to the chosen
 * social accounts immediately, generating a caption/title/hashtags per platform and executing the
 * publishing job without waiting for the scheduler.
 */
public final class PublishNowService {

  /** Outcome for one target account. */
  public record PublishOutcome(
      UUID jobId,
      UUID socialAccountId,
      String platform,
      String accountName,
      String status,
      boolean published,
      String detail,
      String title,
      String caption) {}

  private final VideoProjectRepository projectRepository;
  private final SocialAccountRepository accountRepository;
  private final PublishingJobService publishingJobService;
  private final PublishMetadataService metadataService;
  private final Clock clock;

  public PublishNowService(
      VideoProjectRepository projectRepository,
      SocialAccountRepository accountRepository,
      PublishingJobService publishingJobService,
      PublishMetadataService metadataService,
      Clock clock) {
    this.projectRepository = projectRepository;
    this.accountRepository = accountRepository;
    this.publishingJobService = publishingJobService;
    this.metadataService = metadataService;
    this.clock = clock;
  }

  public List<PublishOutcome> publishNow(
      UUID actorUserId, UUID userId, UUID videoId, List<UUID> socialAccountIds) {
    SocialAccess.requireOwner(userId, actorUserId);
    if (videoId == null || socialAccountIds == null || socialAccountIds.isEmpty()) {
      throw ApplicationException.validation(
          "INVALID_PUBLISH_REQUEST", "videoId and at least one socialAccountId are required.");
    }
    VideoProject project =
        projectRepository
            .findById(videoId)
            .filter(candidate -> candidate.userId().equals(userId))
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "VIDEO_PROJECT_NOT_FOUND", "Video project not found."));
    Instant now = clock.instant();
    List<PublishOutcome> outcomes = new ArrayList<>();
    for (UUID accountId : socialAccountIds.stream().distinct().toList()) {
      SocialAccount account = SocialAccess.requireAccount(accountRepository, userId, accountId);
      PublishMetadataService.PublishCopy copy =
          metadataService.copyFor(
              actorUserId, userId, project.scriptId(), project.title(), account.platform());
      PublishingJob job =
          publishingJobService.create(
              actorUserId,
              userId,
              new PublishingJobService.CreatePublishingJobCommand(
                  videoId,
                  accountId,
                  now,
                  copy.caption(),
                  copy.title(),
                  null,
                  false,
                  "publish-now:" + videoId + ":" + accountId));
      PublishingJobService.PublishOutcome outcome = publishingJobService.publishJob(job.id());
      outcomes.add(
          new PublishOutcome(
              job.id(),
              accountId,
              account.platform().name(),
              account.accountName(),
              outcome.job().status().name(),
              outcome.published(),
              outcome.detail(),
              copy.title(),
              copy.caption()));
    }
    return outcomes;
  }
}
