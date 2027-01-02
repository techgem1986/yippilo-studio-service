package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.application.social.PublishingJobService;
import com.yippilo.studio.application.social.port.PublishingJobRepository;
import com.yippilo.studio.application.social.port.SocialAccountRepository;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.social.ApprovalStatus;
import com.yippilo.studio.domain.social.AuthorizationStatus;
import com.yippilo.studio.domain.social.PublishingJob;
import com.yippilo.studio.domain.social.PublishingStatus;
import com.yippilo.studio.domain.social.SocialAccount;
import com.yippilo.studio.domain.social.SocialPlatform;
import com.yippilo.studio.domain.video.SubtitleStyle;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoResolution;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@Tag("integration")
class PublishingOutcomePersistenceIT extends AbstractIntegrationTest {
  @Autowired private JdbcClient jdbc;
  @Autowired private PublishingJobRepository jobs;
  @Autowired private SocialAccountRepository accounts;
  @Autowired private VideoProjectRepository projects;
  @Autowired private PublishingJobService publishing;

  @Test
  void ownerCanRecordOutcomeWithoutStartingAnUpload() {
    UUID userId = UUID.randomUUID();
    UUID accountId = UUID.randomUUID();
    UUID projectId = UUID.randomUUID();
    UUID jobId = UUID.randomUUID();
    Instant now = Instant.now();
    jdbc.sql("INSERT INTO users (id, email, password_hash, display_name, status) VALUES (?, ?, ?, ?, ?)")
        .params(userId, "publish-outcome-" + userId + "@yippilo.local", "not-a-real-hash", "Test", "ACTIVE")
        .update();
    accounts.upsert(new SocialAccount(accountId, userId, null, SocialPlatform.YOUTUBE,
        "channel-" + userId, "Channel", "CHANNEL", AuthorizationStatus.CONNECTED,
        List.of("youtube.upload"), new byte[] {1}, new byte[] {2}, "v1", now.plusSeconds(3600),
        userId, null, now, now));
    projects.insert(new VideoProject(projectId, userId, null, null, "Video",
        VideoProductionStatus.READY, AspectRatio.PORTRAIT, VideoResolution.P1080, 30, 1,
        null, null, SubtitleStyle.CAPTION_BLOCK, "", false, userId, now, now));
    jobs.insert(new PublishingJob(jobId, userId, projectId, accountId, SocialPlatform.YOUTUBE,
        now, PublishingStatus.FAILED, ApprovalStatus.NOT_REQUIRED, null, 0, "Unknown",
        "", "Video", null, null, null, userId, now, now));

    assertThat(jobs.uploadOutcome(jobId)).isEmpty();
    assertThatThrownBy(() -> publishing.reconcileUpload(
        UUID.randomUUID(), userId, jobId, false, null, "Checked account"))
        .isInstanceOf(RuntimeException.class);
    assertThat(jobs.uploadOutcome(jobId)).isEmpty();
    publishing.reconcileUpload(userId, userId, jobId, false, null, "Checked account");
    assertThat(jobs.uploadOutcome(jobId)).contains("NOT_PUBLISHED");
    assertThat(jobs.findById(jobId).orElseThrow().status()).isEqualTo(PublishingStatus.FAILED);

    publishing.reconcileUpload(userId, userId, jobId, true, "post-123", "Found the post");
    assertThat(jobs.findById(jobId).orElseThrow().status()).isEqualTo(PublishingStatus.PUBLISHED);
    assertThat(jobs.findById(jobId).orElseThrow().externalPostId()).isEqualTo("post-123");
  }
}
