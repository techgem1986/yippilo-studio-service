package com.yippilo.studio.boot.config;

import com.yippilo.studio.application.automation.AutomationAdmissionService;
import com.yippilo.studio.application.automation.AutomationConfigService;
import com.yippilo.studio.application.automation.AutomationRunService;
import com.yippilo.studio.application.automation.AutomationSchedulerService;
import com.yippilo.studio.application.automation.AutomationWorkflowService;
import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.automation.port.AutomationRunDispatcher;
import com.yippilo.studio.application.automation.port.AutomationRunRepository;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.SeriesService;
import com.yippilo.studio.application.content.TopicService;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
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
import com.yippilo.studio.application.video.RenderQualityGate;
import com.yippilo.studio.application.video.VideoProjectService;
import com.yippilo.studio.application.video.VideoRenderService;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Automation workflow wiring (T059-T062): notification service, per-series automation
 * configuration/admission/workflow/scheduler services, the bounded scheduler loop for the
 * worker/local role and startup recovery for runs a crashed worker left RUNNING.
 */
@Configuration
public class AutomationConfiguration {

  @Bean
  public NotificationService notificationService(
      NotificationRepository notificationRepository, IdGenerator idGenerator, Clock clock) {
    return new NotificationService(notificationRepository, idGenerator, clock);
  }

  @Bean
  public AutomationConfigService automationConfigService(
      AutomationConfigRepository configRepository,
      SeriesService seriesService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new AutomationConfigService(
        configRepository, seriesService, auditPort, transactions, idGenerator, clock);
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
      ContentSeriesRepository contentSeriesRepository,
      VideoProjectService videoProjectService,
      VideoRenderService videoRenderService,
      MediaGenerationService mediaGenerationService,
      PublishingJobService publishingJobService,
      SocialAccountService socialAccountService,
      JobService jobService,
      NotificationService notificationService,
      RenderQualityGate qualityGate,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock,
      @Value("${yippilo.automation.render-timeout-ms:600000}") long renderTimeoutMs,
      @Value("${yippilo.automation.render-poll-interval-ms:1000}") long renderPollIntervalMs) {
    return new AutomationWorkflowService(
        configRepository,
        runRepository,
        admissionService,
        topicService,
        scriptService,
        contentSeriesRepository,
        videoProjectService,
        videoRenderService,
        mediaGenerationService,
        publishingJobService,
        socialAccountService,
        jobService,
        notificationService,
        qualityGate,
        auditPort,
        transactions,
        clock,
        new AutomationWorkflowService.Settings(renderTimeoutMs, renderPollIntervalMs));
  }

  @Bean
  public AutomationSchedulerService automationSchedulerService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationRunDispatcher dispatcher,
      IdGenerator idGenerator,
      Clock clock,
      TransactionRunner transactions) {
    return new AutomationSchedulerService(
        configRepository, runRepository, dispatcher, idGenerator, clock, transactions);
  }

  @Bean
  public AutomationRunService automationRunService(
      AutomationConfigRepository configRepository,
      AutomationRunRepository runRepository,
      AutomationSchedulerService schedulerService) {
    return new AutomationRunService(configRepository, runRepository, schedulerService);
  }
}
