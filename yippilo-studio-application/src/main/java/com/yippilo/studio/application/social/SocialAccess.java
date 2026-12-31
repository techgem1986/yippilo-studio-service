package com.yippilo.studio.application.social;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.SocialAccount;
import java.util.UUID;

/** Shared user authorisation and ownership lookups for social/publishing use cases. */
final class SocialAccess {

  private SocialAccess() {}

  static void requireOwner(UUID ownerUserId, UUID actorUserId) {
    OwnerGuard.requireOwner(ownerUserId, actorUserId);
  }

  /** Loads a user-scoped account; accounts from another user answer 404. */
  static SocialAccount requireAccount(
      SocialAccountRepository repository, UUID userId, UUID accountId) {
    return repository
        .findById(accountId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() ->
            ApplicationException.notFound("SOCIAL_ACCOUNT_NOT_FOUND", "Social account not found."));
  }

  /** Loads a user-scoped publishing job; other users answer 404. */
  static PublishingJob requireJob(PublishingJobRepository repository, UUID userId, UUID jobId) {
    return repository
        .findById(jobId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() ->
            ApplicationException.notFound("PUBLISHING_JOB_NOT_FOUND", "Publishing job not found."));
  }
}
