package com.yippilo.studio.application.social.port;

import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Platform publishing port (FR-SOC-002/003/005/006/008/009, T052). Implementations upload a
 * rendered MP4 from an expiring media URL and return the external post ID; they expose
 * provider-specific metadata validation, resumable upload state and status/engagement queries.
 * Errors are classified so retries are safe: never re-send a completed upload.
 */
public interface SocialPublishingProvider {

  SocialPlatform platform();

  /** Validates title/caption/privacy constraints before any upload starts. */
  void validateMetadata(PublishingMetadata metadata);

  /** Marks the provider upload as in-progress (resumable session state when supported). */
  UploadSession beginUpload(SocialAccountCredentials credentials, PublishingMetadata metadata);

  /**
   * Uploads the video from the validated expiring media URL using the given session; returns the
   * external post ID or throws {@link PublishingProviderException}.
   */
  PublishResult upload(
      SocialAccountCredentials credentials,
      UploadSession session,
      PublishingMetadata metadata,
      MediaUrl media);

  /** Reconciles remote status for a previously created upload session (safe retry check). */
  Optional<RemoteUploadStatus> checkUpload(
      SocialAccountCredentials credentials, UploadSession session);

  /** Fetches provider-supported engagement metrics for a published post. */
  Optional<EngagementMetrics> fetchEngagement(
      SocialAccountCredentials credentials, String externalPostId);

  /** Decrypted credentials handed to adapters only inside a publishing call. */
  record SocialAccountCredentials(
      String accessToken, String refreshToken, String externalAccountId) {}

  /** Provider-neutral publishing metadata (FR-SOC-003/009). */
  record PublishingMetadata(
      String title, String caption, String privacy, List<String> tags, boolean reel) {}

  /** Media access details validated before upload. */
  record MediaUrl(String url, String contentType, long sizeBytes, Instant expiresAt) {}

  /** Resumable upload session (empty detail for providers without resumable upload). */
  record UploadSession(String sessionId, String uploadUrl, long bytesUploaded, String detail) {}

  /** Result of a completed upload. */
  record PublishResult(String externalPostId, String detail, boolean mediaStillNeeded) {
    public PublishResult(String externalPostId, String detail) {
      this(externalPostId, detail, false);
    }
  }

  /** Remote status of an upload session: UNKNOWN/IN_PROGRESS/COMPLETED/FAILED. */
  record RemoteUploadStatus(String state, String externalPostId, String detail) {}

  /** Engagement metrics supported by the provider. */
  record EngagementMetrics(
      Long views,
      java.math.BigDecimal watchMinutes,
      Long likes,
      Long comments,
      Long shares,
      String detail) {}

  /** Classified publishing failure; {@code retryable} guides safe retry handling. */
  class PublishingProviderException extends RuntimeException {
    private final String failureCode;
    private final boolean retryable;
    private final boolean authenticationFailure;

    public PublishingProviderException(
        String failureCode, boolean retryable, boolean authenticationFailure, String message) {
      super(message);
      this.failureCode = failureCode;
      this.retryable = retryable;
      this.authenticationFailure = authenticationFailure;
    }

    public String failureCode() {
      return failureCode;
    }

    public boolean retryable() {
      return retryable;
    }

    public boolean authenticationFailure() {
      return authenticationFailure;
    }
  }
}
