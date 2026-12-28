package com.yippilo.studio.application.social.port;

import java.util.Optional;

/**
 * Provider status/reconciliation port for publishing (T053): remote upload state polling so a retry
 * never blindly re-sends an upload and published posts are reconciled before retry.
 */
public interface PublishingStatusPort {

  /** Checks remote state for an upload session (idempotent, safe before retry). */
  Optional<SocialPublishingProvider.RemoteUploadStatus> status(
      SocialPublishingProvider provider,
      SocialPublishingProvider.SocialAccountCredentials credentials,
      SocialPublishingProvider.UploadSession session,
      String externalPostId);
}
