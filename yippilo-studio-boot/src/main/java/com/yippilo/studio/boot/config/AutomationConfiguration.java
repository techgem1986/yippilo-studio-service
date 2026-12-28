package com.yippilo.studio.boot.config;

import com.yippilo.studio.application.automation.AutomationAdmissionService;
import com.yippilo.studio.application.automation.AutomationConfigService;
import com.yippilo.studio.application.automation.AutomationRunService;
import com.yippilo.studio.application.automation.AutomationSchedulerService;
import com.yippilo.studio.application.automation.AutomationWorkflowService;
import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.SeriesService;
import com.yippilo.studio.application.content.TopicService;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.media.MediaGenerationService;
import com.yippilo.studio.application.notification.NotificationService;
import com.yippilo.studio.application.notification.port.NotificationRepository;
import com.yippilo.studio.application.provider.port.BudgetRepository;
import com.yippilo.studio.application.provider.port.UsageRepository;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.PublishingJobService;
import com.yippilo.studio.application.social.SocialAccountService;
import com.yippilo.studio.application.video.VideoProjectService;
import com.yippilo.studio.application.video.VideoRenderService;
import com.yippilo.studio.application.workspace.WorkspaceService;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * Automation workflow wiring (T059-T062): notification service, per-series automation
 * configuration/admission/workflow/scheduler services, the bounded scheduler loop for the
 * worker/local role and startup recovery for runs a crashed worker left RUNNING.
 */
@Configuration
public class AutomationConfiguration {

  private static final Logger log = LoggerFactory.getLogger(AutomationConfiguration.class);

  @Bean
  public NotificationService notificationService(
      NotificationRepository notificationRepository,
      WorkspaceService workspaceService,
      IdGenerator idGenerator,
      Clock clock) {
    return new NotificationService(notificationRepository, workspaceService, idGenerator, clock);
  }

  @Bean
  public AutomationConfigService automationConfigService(
      AutomationConfigRepository configRepository,
      SeriesService seriesService,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new AutomationConfigService(
        configRepository,
        seriesService,
        workspaceService,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  @Bean
  public AutomationAdmissionService automationAdmissionService(
      BudgetRepository budgetRepository, UsageRepository usageRepository, Clock clock) {
    return new AutomationAdmissionService(budgetRepository, usageRepository, clock);
  }

  @Bean
  public AutomationWorkflowService automationWorkflowService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationAdmissionService admissionService,
      TopicService topicService,
      ScriptService scriptService,
      VideoProjectService videoProjectService,
      VideoRenderService videoRenderService,
      MediaGenerationService mediaGenerationService,
      PublishingJobService publishingJobService,
      SocialAccountService socialAccountService,
      JobService jobService,
      NotificationService notificationService,
      AuditPort auditPort,
      Clock clock,
      @Value("${yippilo.automation.render-timeout-ms:600000}") long renderTimeoutMs,
      @Value("${yippilo.automation.render-poll-interval-ms:1000}") long renderPollIntervalMs) {
    return new AutomationWorkflowService(
        configRepository,
        runRepository,
        admissionService,
        topicService,
        scriptService,
        videoProjectService,
        videoRenderService,
        mediaGenerationService,
        publishingJobService,
        socialAccountService,
        jobService,
        notificationService,
        auditPort,
        clock,
        new AutomationWorkflowService.Settings(renderTimeoutMs, renderPollIntervalMs));
  }

  @Bean
  public AutomationSchedulerService automationSchedulerService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationWorkflowService workflowService,
      IdGenerator idGenerator,
      Clock clock) {
    return new AutomationSchedulerService(
        configRepository, runRepository, workflowService, idGenerator, clock);
  }

  @Bean
  public AutomationRunService automationRunService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationSchedulerService schedulerService,
      WorkspaceService workspaceService) {
    return new AutomationRunService(
        configRepository, runRepository, schedulerService, workspaceService);
  }

  /** Fails automation runs a restarted worker abandoned mid-flight (T061/T064). */
  @Bean
  @Order(Ordered.HIGHEST_PRECEDENCE + 25)
  public ApplicationRunner automationRecoveryRunner(
      AutomationSchedulerService schedulerService,
      @Value("${yippilo.automation.stale-run-threshold:1h}") Duration staleRunThreshold) {
    return args -> {
      int recovered = schedulerService.recoverStaleRuns(staleRunThreshold);
      if (recovered > 0) {
        log.warn("Failed {} abandoned automation run(s) after restart", recovered);
      }
    };
  }
}
