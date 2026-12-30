package com.yippilo.studio.boot.config;

import com.yippilo.studio.application.content.PromptTemplateService;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.SeriesService;
import com.yippilo.studio.application.content.TopicService;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.content.port.NicheRepository;
import com.yippilo.studio.application.content.port.PromptTemplateRepository;
import com.yippilo.studio.application.content.port.ScriptRepository;
import com.yippilo.studio.application.content.port.TopicRepository;
import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.jobs.port.BackgroundJobRepository;
import com.yippilo.studio.application.jobs.port.GenerationJobPublisher;
import com.yippilo.studio.application.provider.ProviderInvocationService;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.application.workspace.port.ProjectRepository;
import com.yippilo.studio.worker.concurrency.ConcurrencyLimiter;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires content studio use cases and the durable job state machine to adapter ports. */
@Configuration
public class ContentConfiguration {

  @Bean
  public JobService jobService(
      BackgroundJobRepository backgroundJobRepository, IdGenerator idGenerator, Clock clock) {
    return new JobService(backgroundJobRepository, idGenerator, clock);
  }

  @Bean
  public PromptTemplateService promptTemplateService(
      PromptTemplateRepository promptTemplateRepository,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new PromptTemplateService(
        promptTemplateRepository, workspaceService, auditPort, transactions, idGenerator, clock);
  }

  @Bean
  public SeriesService seriesService(
      ContentSeriesRepository contentSeriesRepository,
      NicheRepository nicheRepository,
      ProjectRepository projectRepository,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new SeriesService(
        contentSeriesRepository,
        nicheRepository,
        projectRepository,
        workspaceService,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  @Bean(name = "generationConcurrencyLimiter")
  public ConcurrencyLimiter generationConcurrencyLimiter(
      @Value("${yippilo.jobs.generation-max-concurrent:4}") int maxConcurrent) {
    return new ConcurrencyLimiter(maxConcurrent);
  }

  @Bean
  public TopicService topicService(
      TopicRepository topicRepository,
      ContentSeriesRepository contentSeriesRepository,
      PromptTemplateService promptTemplateService,
      ProviderInvocationService providerInvocationService,
      JobService jobService,
      GenerationJobPublisher generationJobPublisher,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new TopicService(
        topicRepository,
        contentSeriesRepository,
        promptTemplateService,
        providerInvocationService,
        jobService,
        generationJobPublisher,
        workspaceService,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }

  @Bean
  public ScriptService scriptService(
      ScriptRepository scriptRepository,
      TopicRepository topicRepository,
      ContentSeriesRepository contentSeriesRepository,
      PromptTemplateService promptTemplateService,
      ProviderInvocationService providerInvocationService,
      JobService jobService,
      GenerationJobPublisher generationJobPublisher,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    return new ScriptService(
        scriptRepository,
        topicRepository,
        contentSeriesRepository,
        promptTemplateService,
        providerInvocationService,
        jobService,
        generationJobPublisher,
        workspaceService,
        auditPort,
        transactions,
        idGenerator,
        clock);
  }
}
